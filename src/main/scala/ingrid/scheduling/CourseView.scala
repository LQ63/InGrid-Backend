package ingrid.scheduling

import io.circe.Encoder
import io.circe.generic.semiauto.deriveEncoder
import ingrid.commons.*

/** Wire shapes of a course together with its planning counters.
  *
  * This projection lives in the scheduling slice because its content mostly comes from
  * scheduling (`sessionCount`, `placedCount`, `hasConflict`, `conflicts`). The slices
  * "cohorts", "plans" and "courses" deliver it and - as intended by the backend documentation -
  * access the planning logic exclusively through this interface instead of knowing each
  * other.
  */

final case class LecturerAssignmentDto(
    lecturer: LecturerRef,
    swsShare: Option[BigDecimal],
    order: Int,
    responsible: Boolean
)
object LecturerAssignmentDto:
  given Encoder[LecturerAssignmentDto] = deriveEncoder

  def of(s: Snapshot, a: LecturerAssignment): Option[LecturerAssignmentDto] =
    s.lecturerById
      .get(a.lecturerId)
      .map(l => LecturerAssignmentDto(LecturerRef.of(l), a.swsShare, a.order, a.responsible))

final case class CourseDto(
    id: String,
    title: String,
    abbreviation: Option[String],
    `type`: CourseType,
    number: Option[String],
    sws: BigDecimal,
    groups: Int,
    kind: CourseKind,
    weeks: List[Int],
    expectedParticipants: Option[Int],
    maxParticipants: Option[Int],
    language: Language,
    lecturers: List[LecturerAssignmentDto],
    cohortIds: List[String],
    parentId: Option[String],
    sessionCount: Int,
    placedCount: Int,
    hasConflict: Boolean,
    conflicts: List[Conflict],
    /** Only filled for `tree=true`. */
    children: List[CourseDto]
)
object CourseDto:
  import JsonCodecs.given
  // A Scala 3 `given` without parameters is a lazy val - so the self-reference via `children`
  // is not a problem.
  given Encoder[CourseDto] = deriveEncoder

  def of(s: Snapshot, c: Course, tree: Boolean = false): CourseDto =
    val sessions = s.sessionsFor(c.id)
    CourseDto(
      id = c.id,
      title = c.title,
      abbreviation = c.abbreviation,
      `type` = c.courseType,
      number = c.number,
      sws = c.sws,
      groups = c.groups,
      kind = c.kind,
      weeks = c.weeks,
      expectedParticipants = c.expectedParticipants,
      maxParticipants = c.maxParticipants,
      language = c.language,
      lecturers = c.lecturers.sortBy(_.order).flatMap(LecturerAssignmentDto.of(s, _)),
      cohortIds = c.cohortIds,
      parentId = c.parentId,
      sessionCount = sessions.size,
      placedCount = Projections.placedCount(sessions),
      hasConflict = Projections.hasConflict(s, c),
      conflicts = Projections.conflictsOf(s, c),
      children = if tree then s.childrenOf(c.id).map(of(s, _, tree = false)) else Nil
    )

  /** Sorting of the course list: lecture, followed by its exercises. */
  def sorted(courses: List[Course]): List[Course] =
    courses.sortBy(c => (c.parentId.getOrElse(c.id), c.parentId.isDefined, c.id))

  /** List for `tree=true`: exercises hang below their lecture and are left out at the top level. */
  def tree(s: Snapshot, courses: List[Course]): List[CourseDto] =
    val ids = courses.map(_.id).toSet
    courses
      .filter(c => c.parentId.forall(p => !ids.contains(p)))
      .sortBy(_.id)
      .map(of(s, _, tree = true))

  /** List depending on the `tree` flag. */
  def list(s: Snapshot, courses: List[Course], asTree: Boolean): List[CourseDto] =
    if asTree then tree(s, courses) else sorted(courses).map(of(s, _))

/** Detail panel: like `CourseDto`, plus the parent reference and the sessions. */
final case class CourseDetailDto(
    id: String,
    title: String,
    abbreviation: Option[String],
    `type`: CourseType,
    number: Option[String],
    sws: BigDecimal,
    groups: Int,
    kind: CourseKind,
    weeks: List[Int],
    expectedParticipants: Option[Int],
    maxParticipants: Option[Int],
    language: Language,
    lecturers: List[LecturerAssignmentDto],
    cohortIds: List[String],
    parentId: Option[String],
    sessionCount: Int,
    placedCount: Int,
    hasConflict: Boolean,
    conflicts: List[Conflict],
    parent: Option[CourseRef],
    children: List[CourseDto],
    sessions: List[SessionDto]
)
object CourseDetailDto:
  import JsonCodecs.given
  given Encoder[CourseDetailDto] = deriveEncoder

  def of(s: Snapshot, c: Course): CourseDetailDto =
    val base = CourseDto.of(s, c)
    CourseDetailDto(
      id = base.id,
      title = base.title,
      abbreviation = base.abbreviation,
      `type` = base.`type`,
      number = base.number,
      sws = base.sws,
      groups = base.groups,
      kind = base.kind,
      weeks = base.weeks,
      expectedParticipants = base.expectedParticipants,
      maxParticipants = base.maxParticipants,
      language = base.language,
      lecturers = base.lecturers,
      cohortIds = base.cohortIds,
      parentId = base.parentId,
      sessionCount = base.sessionCount,
      placedCount = base.placedCount,
      hasConflict = base.hasConflict,
      conflicts = base.conflicts,
      parent = c.parentId.flatMap(s.courseById.get).map(CourseRef.of),
      children = s.childrenOf(c.id).map(CourseDto.of(s, _)),
      sessions = s.sessionsFor(c.id).map(Projections.sessionDto(s, _))
    )
