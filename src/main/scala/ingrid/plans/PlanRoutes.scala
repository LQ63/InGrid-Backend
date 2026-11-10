package ingrid.plans

import cats.effect.IO
import io.circe.{Decoder, Encoder}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import org.http4s.{Charset, EntityEncoder, Header, HttpRoutes, MediaType, Response, Status}
import org.http4s.circe.CirceEntityDecoder.given
import org.http4s.circe.CirceEntityEncoder.given
import org.http4s.dsl.io.*
import org.http4s.headers.`Content-Type`
import org.typelevel.ci.CIString
import ingrid.commons.*
import ingrid.commons.JsonCodecs.given
import ingrid.http.Params
import ingrid.http.Params.*
import ingrid.scheduling.{ConflictRules, CourseDto, Projections, SessionPlan}

final case class PlanDto(
    id: String,
    cohort: CohortRef,
    term: TermDto,
    status: PlanStatus,
    updatedAt: String,
    placedCount: Int,
    eventCount: Int,
    conflictCount: Int
)
object PlanDto:
  given Encoder[PlanDto] = deriveEncoder

  def of(s: Snapshot, p: Plan): PlanDto =
    val sessions = Projections.planSessions(s, p)
    PlanDto(
      id = p.id,
      cohort = CohortRef.of(s, s.requireCohort(p.cohortId)),
      term = TermDto.of(s.requireTerm(p.termId)),
      status = p.status,
      updatedAt = p.updatedAt,
      placedCount = Projections.placedCount(sessions),
      eventCount = sessions.size,
      conflictCount = Projections.conflictCount(s, sessions)
    )

/** Where the courses of a new plan come from. */
enum PlanSource:
  case Catalog
  case Copy(planId: String)

object PlanSource:
  given Decoder[PlanSource] = Decoder.instance { c =>
    c.get[String]("type").flatMap {
      case "catalog" => Right(Catalog)
      case "copy"    => c.get[String]("planId").map(Copy.apply)
      case other =>
        Left(io.circe.DecodingFailure(s"source.type muss catalog oder copy sein, war '$other'", c.history))
    }
  }

final case class PlanCreate(termId: String, cohortId: String, source: PlanSource)
object PlanCreate:
  given Decoder[PlanCreate] = deriveDecoder

/** Slice "plans": overview, creation from catalog or template, course list, CSV export. */
final class PlanRoutes(store: Store, clock: Clock):

  val routes: HttpRoutes[IO] = HttpRoutes.of[IO] {

    case GET -> Root / "plans" :? TermIdParam(termId)
        +& PlanStatusParam(statusParam)
        +& CohortIdParam(cohortId)
        +& PastParam(pastParam) =>
      store
        .query { s =>
          val status = Params.opt(statusParam, "status")
          val past   = Params.flag(pastParam, "past")
          termId.foreach(s.requireTerm)
          s.plans
            .filter(p => termId.forall(_ == p.termId))
            .filter(p => status.forall(_ == p.status))
            .filter(p => cohortId.forall(_ == p.cohortId))
            .filter(p => !past || isPast(s, p))
            .map(PlanDto.of(s, _))
        }
        .flatMap(Ok(_))

    case req @ POST -> Root / "plans" =>
      req.as[PlanCreate].flatMap { body =>
        store
          .mutate { s =>
            val cohort = s.requireCohort(body.cohortId)
            s.requireTerm(body.termId)
            if cohort.termId != body.termId then
              throw ApiError.badRequest(
                s"Kohorte ${cohort.id} gehört zu Semester ${cohort.termId}, nicht zu ${body.termId}"
              )
            if s.planByCohortId.contains(cohort.id) then
              throw ApiError.conflict(s"Kohorte ${cohort.id} hat bereits einen Plan")

            val plan = Plan(
              id = nextPlanId(s),
              cohortId = cohort.id,
              termId = body.termId,
              status = PlanStatus.InProgress,
              updatedAt = clock.now
            )
            val withPlan = s.withPlans(s.plans :+ plan)
            val next = body.source match
              case PlanSource.Catalog     => unplaceAll(withPlan, cohort.id)
              case PlanSource.Copy(from)  => copyFrom(withPlan, from, cohort)
            (next, PlanDto.of(next, plan))
          }
          .flatMap(Created(_))
      }

    case GET -> Root / "plans" / planId =>
      store.query(s => PlanDto.of(s, s.requirePlan(planId))).flatMap(Ok(_))

    case GET -> Root / "plans" / planId / "courses" :? TreeParam(treeParam)
        +& HiddenParam(hiddenParam) =>
      store
        .query { s =>
          val tree          = Params.flag(treeParam, "tree")
          val includeHidden = Params.flag(hiddenParam, "includeHidden")
          val plan          = s.requirePlan(planId)
          val courses       = s.coursesOf(plan.cohortId).filter(c => includeHidden || !c.hidden)
          CourseDto.list(s, courses, tree)
        }
        .flatMap(Ok(_))

    case GET -> Root / "plans" / planId / "export.csv" =>
      store.query(s => csvFor(s, s.requirePlan(planId))).map { case (filename, body) =>
        // The encoder has to be chosen explicitly: because of the imported CirceEntityEncoder
        // there is also a JSON encoder for String, which would wrap the CSV file in quotes.
        Response[IO](Status.Ok)
          .withEntity(body)(using EntityEncoder.stringEncoder[IO])
          .withContentType(`Content-Type`(MediaType.text.csv, Charset.`UTF-8`))
          .putHeaders(
            Header.Raw(CIString("Content-Disposition"), s"""attachment; filename="$filename"""")
          )
      }
  }

  /** Catalog: the courses stay, nothing is scheduled. */
  private def unplaceAll(s: Snapshot, cohortId: String): Snapshot =
    val ids = s.coursesOf(cohortId).map(_.id).toSet
    s.withSessions(s.sessions.map {
      case x if ids.contains(x.courseId) => x.copy(placement = None)
      case x                             => x
    })

  /** Copy: take over the courses of the template plan, including times, rooms and the
    * lecture-exercise link. IDs are reassigned, `parentId` is rewritten.
    */
  private def copyFrom(s: Snapshot, sourcePlanId: String, target: Cohort): Snapshot =
    val source = s.requirePlan(sourcePlanId)
    if source.cohortId == target.id then
      throw ApiError.badRequest("Ein Plan kann nicht aus sich selbst kopiert werden")

    val template = s.coursesOf(source.cohortId)
    if template.isEmpty then
      throw ApiError.badRequest(s"Plan $sourcePlanId hat keine Veranstaltungen als Vorlage")

    val startId = nextCourseNumber(s)
    val idMap   = template.map(_.id).zipWithIndex.map((old, i) => old -> s"e${startId + i}").toMap

    val copies = template.map { c =>
      c.copy(
        id = idMap(c.id),
        cohortIds = List(target.id),
        parentId = c.parentId.flatMap(idMap.get)
      )
    }
    val copiedSessions = copies.flatMap { c =>
      val original = s.sessionsFor(idMap.map(_.swap)(c.id))
      SessionPlan.regenerate(c, original.map(x => x.copy(courseId = c.id)))
    }
    s.withCourses(s.courses ++ copies).withSessions(s.sessions ++ copiedSessions)

  /** Semicolon-separated, UTF-8 with BOM, including the column "Gehört zu" (belongs to). */
  private def csvFor(s: Snapshot, plan: Plan): (String, String) =
    val cohort = s.requireCohort(plan.cohortId)
    val term   = s.requireTerm(plan.termId)
    val header = List(
      "Veranstaltung", "Kürzel", "Typ", "SWS", "Gruppe", "Teil",
      "Tag", "Von", "Bis", "Raum", "Dozent:in", "Wochen", "Gehört zu", "Konflikte"
    )
    val rows =
      for
        course  <- CourseDto.sorted(s.coursesOf(plan.cohortId))
        session <- s.sessionsFor(course.id)
      yield
        val placement = session.placement
        val slot      = placement.flatMap(p => s.timeslot(p.slot))
        List(
          course.title,
          course.abbreviation.getOrElse(""),
          course.courseType.code,
          course.sws.toString,
          session.group.toString,
          session.part.toString,
          placement.flatMap(p => Grid.dayNames.lift(p.day)).getOrElse(""),
          slot.map(_.start).getOrElse(""),
          slot.map(_.end).getOrElse(""),
          placement.flatMap(_.roomId).flatMap(s.roomById.get).map(_.name).getOrElse(""),
          course.lecturers
            .sortBy(_.order)
            .flatMap(a => s.lecturerById.get(a.lecturerId))
            .map(_.displayName)
            .mkString(", "),
          if course.weeks.isEmpty then "alle" else course.weeks.mkString(" "),
          course.parentId.flatMap(s.courseById.get).map(_.title).getOrElse(""),
          ConflictRules.conflictsOf(s, session).map(_.code.code).mkString(" ")
        )

    val body = "﻿" + (header :: rows).map(_.map(escape).mkString(";")).mkString("\r\n")
    // Example from the specification: AIN3_WiSe2026-27.csv - no spaces, slash becomes a hyphen.
    val label = CohortRef.of(s, cohort).label.replace(" ", "")
    val name  = s"${label}_${term.label.replace("/", "-").replace(" ", "")}.csv"
    (name, body)

  private def escape(field: String): String =
    if field.exists(c => c == ';' || c == '"' || c == '\n' || c == '\r') then
      "\"" + field.replace("\"", "\"\"") + "\""
    else field

  /** Past means: the lecture period of the term is over. */
  private def isPast(s: Snapshot, p: Plan): Boolean =
    s.termById.get(p.termId).exists(_.endDate < clock.today)

  private def nextPlanId(s: Snapshot): String =
    val used = s.plans.map(_.id).flatMap {
      case id if id.startsWith("p") => id.drop(1).toIntOption
      case _                        => None
    }
    s"p${used.maxOption.getOrElse(0) + 1}"

  private def nextCourseNumber(s: Snapshot): Int =
    val used = s.courses.map(_.id).flatMap {
      case id if id.startsWith("e") => id.drop(1).toIntOption
      case _                        => None
    }
    used.maxOption.getOrElse(0) + 1
