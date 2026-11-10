package ingrid.courses

import cats.effect.IO
import org.http4s.HttpRoutes
import org.http4s.circe.CirceEntityDecoder.given
import org.http4s.circe.CirceEntityEncoder.given
import org.http4s.dsl.io.*
import ingrid.commons.*
import ingrid.http.Params
import ingrid.http.Params.*
import ingrid.scheduling.{CourseDetailDto, CourseDto, Projections, SessionPlan}

/** Slice "courses": create, update, delete, link, and the sessions of a course.
  *
  * Sessions are not an input field - the server creates them from `groups` and `sws` and removes
  * them again when one of the two decreases.
  */
final class CourseRoutes(store: Store):

  val routes: HttpRoutes[IO] = HttpRoutes.of[IO] {

    case req @ POST -> Root / "courses" =>
      req.as[CourseCreate].flatMap { body =>
        store
          .mutate { s =>
            val cohort = s.requireCohort(body.cohortId)
            body.lecturerId.foreach(s.requireLecturer)
            body.parentId.foreach(s.requireCourse)
            val sws    = body.sws.getOrElse(BigDecimal(2))
            val groups = body.groups.getOrElse(1)
            requireSws(sws)
            requireGroups(groups)
            requireWeeks(s, cohort.termId, body.weeks.getOrElse(Nil))

            val course = Course(
              id = nextCourseId(s),
              number = None,
              title = body.title,
              abbreviation = body.abbreviation,
              courseType = body.`type`,
              sws = sws,
              groups = groups,
              kind = body.kind.getOrElse(CourseKind.Weekly),
              weeks = body.weeks.getOrElse(Nil),
              expectedParticipants = body.expectedParticipants,
              maxParticipants = None,
              language = Language.German,
              lecturers = body.lecturerId.toList.map(LecturerAssignment(_, None, 1, true)),
              cohortIds = List(cohort.id),
              parentId = body.parentId
            )
            val next = SessionPlan.applyTo(s.withCourses(s.courses :+ course), course)
            (next, CourseDetailDto.of(next, course))
          }
          .flatMap(Created(_))
      }

    case GET -> Root / "courses" / courseId =>
      store.query(s => CourseDetailDto.of(s, s.requireCourse(courseId))).flatMap(Ok(_))

    case req @ PATCH -> Root / "courses" / courseId =>
      req.as[CourseUpdate].flatMap { body =>
        store
          .mutate { s =>
            val course = s.requireCourse(courseId)
            if body == CourseUpdate.empty then
              throw ApiError.badRequest("Mindestens ein Feld muss angegeben werden")
            body.parentId.flatten.foreach { parentId =>
              if parentId == courseId then
                throw ApiError.badRequest("Eine Veranstaltung kann nicht sich selbst zugeordnet werden")
              s.requireCourse(parentId)
            }
            val sws    = body.sws.getOrElse(course.sws)
            val groups = body.groups.getOrElse(course.groups)
            requireSws(sws)
            requireGroups(groups)
            val weeks = body.weeks.getOrElse(course.weeks)
            s.termOf(course).foreach(requireWeeks(s, _, weeks))

            val updated = course.copy(
              sws = sws,
              groups = groups,
              kind = body.kind.getOrElse(course.kind),
              weeks = weeks,
              parentId = body.parentId.getOrElse(course.parentId)
            )
            val next = SessionPlan.applyTo(s.replaceCourse(updated), updated)
            (next, CourseDetailDto.of(next, updated))
          }
          .flatMap(Ok(_))
      }

    case DELETE -> Root / "courses" / courseId :? CascadeParam(cascadeParam) =>
      store
        .mutate { s =>
          val cascade  = Params.flag(cascadeParam, "cascade")
          val course   = s.requireCourse(courseId)
          val children = s.childrenOf(courseId)
          if children.nonEmpty && !cascade then
            throw ApiError.conflict(
              s"Veranstaltung $courseId hat ${children.size} verknüpfte Veranstaltungen; " +
                "mit cascade=true mitlöschen"
            )
          val removed = (course :: (if cascade then children else Nil)).map(_.id).toSet
          val next = s
            .withCourses(s.courses.filterNot(c => removed.contains(c.id)))
            .withSessions(s.sessions.filterNot(x => removed.contains(x.courseId)))
          (next, ())
        }
        .flatMap(_ => NoContent())

    case GET -> Root / "courses" / courseId / "children" =>
      store
        .query { s =>
          s.requireCourse(courseId)
          s.childrenOf(courseId).map(CourseDto.of(s, _))
        }
        .flatMap(Ok(_))

    case req @ POST -> Root / "courses" / courseId / "children" =>
      req.as[CourseChildCreate].flatMap { body =>
        store
          .mutate { s =>
            val parent = s.requireCourse(courseId)
            body.lecturerId.foreach(s.requireLecturer)
            val sws    = body.sws.getOrElse(BigDecimal(2))
            val groups = body.groups.getOrElse(1)
            requireSws(sws)
            requireGroups(groups)

            // Title, abbreviation, lecturer, participants and recurrence are inherited from the lecture.
            val lecturers = body.lecturerId
              .map(id => List(LecturerAssignment(id, None, 1, true)))
              .getOrElse(parent.lecturers)
            val child = parent.copy(
              id = nextCourseId(s),
              courseType = body.`type`,
              sws = sws,
              groups = groups,
              lecturers = lecturers,
              parentId = Some(parent.id)
            )
            val next = SessionPlan.applyTo(s.withCourses(s.courses :+ child), child)
            (next, CourseDetailDto.of(next, child))
          }
          .flatMap(Created(_))
      }

    case GET -> Root / "courses" / courseId / "sessions" =>
      store
        .query { s =>
          s.requireCourse(courseId)
          s.sessionsFor(courseId).map(Projections.sessionDto(s, _))
        }
        .flatMap(Ok(_))
  }

  /** Next free `e<n>` ID, matching the scheme of the demo data. */
  private def nextCourseId(s: Snapshot): String =
    val used = s.courses.map(_.id).flatMap {
      case id if id.startsWith("e") => id.drop(1).toIntOption
      case _                        => None
    }
    s"e${used.maxOption.getOrElse(0) + 1}"

  private def requireSws(sws: BigDecimal): Unit =
    if sws <= 0 then throw ApiError.badRequest("sws muss grösser als 0 sein")

  private def requireGroups(groups: Int): Unit =
    if groups < 1 then throw ApiError.badRequest("groups muss mindestens 1 sein")

  private def requireWeeks(s: Snapshot, termId: String, weeks: List[Int]): Unit =
    val available = s.weeksOf(termId).map(_.week).toSet
    weeks.find(w => !available.contains(w)).foreach { w =>
      throw ApiError.badRequest(s"Woche $w gibt es im Semester $termId nicht")
    }
