package ingrid.commons

import io.circe.Encoder
import io.circe.generic.semiauto.deriveEncoder

/** Wire DTOs shared by several slices.
  *
  * Route-specific DTOs live in their respective slice. Only the shapes that appear in several
  * responses are defined here - above all the `*Ref` short forms and the calendar.
  *
  * The field names match the API specification exactly, hence `type` in backticks.
  */

final case class ErrorDto(code: String, message: String)
object ErrorDto:
  given Encoder[ErrorDto] = deriveEncoder

/** Term in wire form. Lives here because two slices deliver it (master data and plans);
  * the mapping is a pure renaming without business logic.
  */
final case class TermDto(
    id: String,
    `type`: TermType,
    startYear: Int,
    startDate: String,
    endDate: String,
    label: String
)
object TermDto:
  import JsonCodecs.given
  given Encoder[TermDto] = deriveEncoder

  def of(t: Term): TermDto =
    TermDto(t.id, t.kind, t.startYear, t.startDate, t.endDate, t.label)

final case class RoomRef(id: String, name: String)
object RoomRef:
  given Encoder[RoomRef] = deriveEncoder
  def of(room: Room): RoomRef = RoomRef(room.id, room.name)

final case class LecturerRef(id: String, displayName: String)
object LecturerRef:
  given Encoder[LecturerRef] = deriveEncoder
  def of(l: Lecturer): LecturerRef = LecturerRef(l.id, l.displayName)

final case class CohortRef(id: String, label: String)
object CohortRef:
  given Encoder[CohortRef] = deriveEncoder

  /** Label such as "AIN 3" - program abbreviation plus semester level. */
  def of(s: Snapshot, c: Cohort): CohortRef =
    val label = s.programById.get(c.programId).fold(c.id)(p => s"${p.abbreviation} ${c.semester}")
    CohortRef(c.id, label)

final case class CourseRef(
    id: String,
    title: String,
    abbreviation: Option[String],
    `type`: CourseType
)
object CourseRef:
  import JsonCodecs.given
  given Encoder[CourseRef] = deriveEncoder
  def of(c: Course): CourseRef = CourseRef(c.id, c.title, c.abbreviation, c.courseType)

final case class PlacementDto(day: Int, slot: Int, room: Option[RoomRef])
object PlacementDto:
  given Encoder[PlacementDto] = deriveEncoder

  def of(s: Snapshot, p: Placement): PlacementDto =
    PlacementDto(p.day, p.slot, p.roomId.flatMap(s.roomById.get).map(RoomRef.of))

final case class SessionDto(
    id: String,
    courseId: String,
    group: Int,
    part: Int,
    label: Option[String],
    sws: BigDecimal,
    placement: Option[PlacementDto],
    conflicts: List[Conflict]
)
object SessionDto:
  import JsonCodecs.given
  given Encoder[SessionDto] = deriveEncoder

/** An entry in the weekly calendar. */
final case class ScheduleEntryDto(
    sessionId: String,
    courseId: String,
    title: String,
    abbreviation: Option[String],
    `type`: CourseType,
    day: Int,
    slot: Int,
    room: Option[RoomRef],
    lecturers: List[LecturerRef],
    cohorts: List[CohortRef],
    groupLabel: Option[String],
    weeks: List[Int],
    hasConflict: Boolean
)
object ScheduleEntryDto:
  import JsonCodecs.given
  given Encoder[ScheduleEntryDto] = deriveEncoder

/** Calendar of a room, a lecturer or a cohort.
  *
  * `week = None` is the regular weekly plan. `unavailable` is only filled in the lecturer calendar.
  */
final case class ScheduleDto(
    week: Option[Int],
    entries: List[ScheduleEntryDto],
    unavailable: List[UnavailableTime]
)
object ScheduleDto:
  import JsonCodecs.given
  given Encoder[ScheduleDto] = deriveEncoder
