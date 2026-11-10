package ingrid.lecturers

import cats.effect.IO
import io.circe.Encoder
import io.circe.generic.semiauto.deriveEncoder
import org.http4s.HttpRoutes
import org.http4s.circe.CirceEntityEncoder.given
import org.http4s.dsl.io.*
import ingrid.commons.*
import ingrid.commons.JsonCodecs.given
import ingrid.http.Params
import ingrid.http.Params.*
import ingrid.scheduling.Projections

final case class LecturerDto(
    id: String,
    displayName: String,
    firstName: Option[String],
    lastName: String,
    title: Option[String],
    academicDegree: Option[String],
    department: Option[String],
    status: LecturerStatus,
    eventCount: Int,
    unavailable: List[UnavailableTime]
)
object LecturerDto:
  given Encoder[LecturerDto] = deriveEncoder

  def of(s: Snapshot, l: Lecturer): LecturerDto =
    LecturerDto(
      id = l.id,
      displayName = l.displayName,
      firstName = l.firstName,
      lastName = l.lastName,
      title = l.title,
      academicDegree = l.academicDegree,
      department = l.department,
      status = l.status,
      eventCount = Projections.lecturerEventCount(s, l.id),
      unavailable = l.unavailable
    )

/** Slice "lecturers": list with search and the weekly schedule including unavailable times. */
final class LecturerRoutes(store: Store):

  val routes: HttpRoutes[IO] = HttpRoutes.of[IO] {

    case GET -> Root / "lecturers" :? QParam(q) +& TermIdParam(termId) =>
      store
        .query { s =>
          termId.foreach(s.requireTerm)
          s.lecturers
            .filter(l => q.forall(matches(l, _)))
            .map(LecturerDto.of(s, _))
        }
        .flatMap(Ok(_))

    case GET -> Root / "lecturers" / lecturerId / "schedule" :? TermIdParam(termIdParam)
        +& WeekParam(weekParam) =>
      store
        .query { s =>
          val termId   = Params.required(termIdParam, "termId")
          val week     = Params.opt(weekParam, "week")
          val lecturer = s.requireLecturer(lecturerId)
          s.requireTerm(termId)
          Projections.schedule(
            s,
            Projections.lecturerSessions(s, lecturerId, Some(termId), week),
            week,
            // The hatching in the calendar: `unavailable` is only filled here.
            lecturer.unavailable
          )
        }
        .flatMap(Ok(_))
  }

  private def matches(l: Lecturer, q: String): Boolean =
    val needle = q.trim.toLowerCase
    needle.isEmpty ||
      List(Some(l.lastName), l.firstName, Some(l.displayName), l.department).flatten
        .exists(_.toLowerCase.contains(needle))
