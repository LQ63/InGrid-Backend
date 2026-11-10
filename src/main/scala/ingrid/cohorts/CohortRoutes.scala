package ingrid.cohorts

import cats.effect.IO
import io.circe.{Decoder, Encoder}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import org.http4s.HttpRoutes
import org.http4s.circe.CirceEntityDecoder.given
import org.http4s.circe.CirceEntityEncoder.given
import org.http4s.dsl.io.*
import ingrid.commons.*
import ingrid.commons.JsonCodecs.given
import ingrid.http.Params
import ingrid.http.Params.*
import ingrid.scheduling.{CourseDto, Projections}

final case class CohortDto(
    id: String,
    label: String,
    program: Program,
    semester: Int,
    termId: String,
    students: Option[Int],
    placedCount: Int,
    eventCount: Int,
    planId: Option[String]
)
object CohortDto:
  given Encoder[CohortDto] = deriveEncoder

  def of(s: Snapshot, c: Cohort): CohortDto =
    val sessions = Projections.allCohortSessions(s, c.id)
    CohortDto(
      id = c.id,
      label = CohortRef.of(s, c).label,
      program = s.requireProgram(c.programId),
      semester = c.semester,
      termId = c.termId,
      students = c.students,
      placedCount = Projections.placedCount(sessions),
      eventCount = sessions.size,
      planId = s.planByCohortId.get(c.id).map(_.id)
    )

final case class CohortCreate(
    programId: String,
    semester: Int,
    termId: String,
    students: Option[Int]
)
object CohortCreate:
  given Decoder[CohortCreate] = deriveDecoder

/** Slice "study programs & cohorts": study programs, cohort list, courses and weekly schedule. */
final class CohortRoutes(store: Store):

  val routes: HttpRoutes[IO] = HttpRoutes.of[IO] {

    case GET -> Root / "programs" =>
      store.query(_.programs).flatMap(Ok(_))

    case GET -> Root / "programs" / programId / "cohorts" :? TermIdParam(termIdParam) =>
      store
        .query { s =>
          val termId = Params.required(termIdParam, "termId")
          s.requireProgram(programId)
          s.requireTerm(termId)
          s.cohorts
            .filter(c => c.programId == programId && c.termId == termId)
            .sortBy(_.semester)
            .map(CohortDto.of(s, _))
        }
        .flatMap(Ok(_))

    case GET -> Root / "cohorts" :? QParam(q)
        +& ProgramIdParam(programId)
        +& SemesterParam(semesterParam)
        +& TermIdParam(termId) =>
      store
        .query { s =>
          val semester = Params.opt(semesterParam, "semester")
          termId.foreach(s.requireTerm)
          s.cohorts
            .filter(c => programId.forall(_ == c.programId))
            .filter(c => semester.forall(_ == c.semester))
            .filter(c => termId.forall(_ == c.termId))
            .filter(c => q.forall(needle => matches(s, c, needle)))
            .sortBy(c => (c.programId, c.semester))
            .map(CohortDto.of(s, _))
        }
        .flatMap(Ok(_))

    case req @ POST -> Root / "cohorts" =>
      req.as[CohortCreate].flatMap { body =>
        store
          .mutate { s =>
            s.requireProgram(body.programId)
            s.requireTerm(body.termId)
            if body.semester < 1 then
              throw ApiError.badRequest("semester muss mindestens 1 sein")
            val exists = s.cohorts.exists(c =>
              c.programId == body.programId && c.semester == body.semester && c.termId == body.termId
            )
            if exists then
              throw ApiError.conflict(
                s"Kohorte ${body.programId} ${body.semester} gibt es im Semester ${body.termId} schon"
              )
            // ID scheme of the demo data: study program plus semester level, e.g. "inf3".
            val cohort = Cohort(
              id = s"${body.programId}${body.semester}",
              programId = body.programId,
              semester = body.semester,
              termId = body.termId,
              students = body.students
            )
            val next = s.withCohorts(s.cohorts :+ cohort)
            (next, CohortDto.of(next, cohort))
          }
          .flatMap(Created(_))
      }

    case GET -> Root / "cohorts" / cohortId =>
      store.query(s => CohortDto.of(s, s.requireCohort(cohortId))).flatMap(Ok(_))

    case GET -> Root / "cohorts" / cohortId / "courses" :? TermIdParam(termIdParam)
        +& QParam(q)
        +& CourseTypeParam(typeParam)
        +& LecturerIdParam(lecturerId)
        +& DayParam(dayParam)
        +& CourseStatusParam(statusParam)
        +& TreeParam(treeParam)
        +& HiddenParam(hiddenParam) =>
      store
        .query { s =>
          val termId        = Params.required(termIdParam, "termId")
          val courseType    = Params.opt(typeParam, "type")
          val day           = Params.opt(dayParam, "day")
          val status        = Params.opt(statusParam, "status")
          val tree          = Params.flag(treeParam, "tree")
          val includeHidden = Params.flag(hiddenParam, "includeHidden")
          val cohort        = s.requireCohort(cohortId)
          s.requireTerm(termId)
          day.foreach(d =>
            if !Grid.validDay(d) then throw ApiError.badRequest("day muss zwischen 0 und 4 liegen")
          )

          // Only the requested term.
          if cohort.termId != termId then Nil
          else
            val filtered = s
              .coursesOf(cohortId)
              .filter(c => includeHidden || !c.hidden)
              .filter(c => courseType.forall(_ == c.courseType))
              .filter(c => lecturerId.forall(c.lecturerIds.contains))
              .filter(c => q.forall(needle => titleMatches(c, needle)))
              .filter(c => day.forall(d => onDay(s, c, d)))
              .filter(c => status.forall(_ == Projections.placementStatus(s, c)))
            CourseDto.list(s, filtered, tree)
        }
        .flatMap(Ok(_))

    case GET -> Root / "cohorts" / cohortId / "schedule" :? TermIdParam(termIdParam)
        +& WeekParam(weekParam) =>
      store
        .query { s =>
          val termId = Params.required(termIdParam, "termId")
          val week   = Params.opt(weekParam, "week")
          s.requireCohort(cohortId)
          s.requireTerm(termId)
          Projections.schedule(s, Projections.cohortSessions(s, cohortId, Some(termId), week), week)
        }
        .flatMap(Ok(_))
  }

  private def titleMatches(c: Course, q: String): Boolean =
    val needle = q.trim.toLowerCase
    needle.isEmpty ||
      List(Some(c.title), c.abbreviation, c.number).flatten.exists(_.toLowerCase.contains(needle))

  private def onDay(s: Snapshot, c: Course, day: Int): Boolean =
    s.sessionsFor(c.id).exists(_.placement.exists(_.day == day))

  private def matches(s: Snapshot, c: Cohort, q: String): Boolean =
    val needle = q.trim.toLowerCase
    needle.isEmpty || CohortRef.of(s, c).label.toLowerCase.contains(needle) ||
      s.programById.get(c.programId).exists(_.name.toLowerCase.contains(needle))
