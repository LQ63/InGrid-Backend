package ingrid.commons

import scala.math.BigDecimal.RoundingMode

/** Core entities of the domain according to domain model v3 and Raumplanung API 0.3.0.
  *
  * Mapping of API terms to the domain model (cf. spec header):
  * `term` = Semester, `program` = Studiengang, `cohort` = Studiengruppe,
  * `course` = Lehrveranstaltung, `session` = Termin, `lecturer` = Lehrperson, `room` = Raum.
  *
  * Unlike the old model, the schedulable unit is the **session** (`Session`), not the course:
  * a course with `groups` parallel groups and `sws` weekly contact hours (SWS) has
  * `groups * ceil(sws / 2)` sessions.
  *
  * Following ADR-0007 the identifiers are English; the enum codes keep the spelling of the API
  * specification (German constants from the domain model, e.g. `VORLESUNG`).
  */

// ---------------------------------------------------------------- Enumerations

enum TermType(val code: String):
  case Winter extends TermType("WINTERSEMESTER")
  case Summer extends TermType("SOMMERSEMESTER")

enum Language(val code: String):
  case German  extends Language("DEUTSCH")
  case English extends Language("ENGLISCH")

enum Building(val code: String):
  case A          extends Building("A")
  case B          extends Building("B")
  case Bibliothek extends Building("BIBLIOTHEK")
  case BO         extends Building("BO")
  case BW         extends Building("BW")
  case C          extends Building("C")
  case E          extends Building("E")
  case F          extends Building("F")
  case G          extends Building("G")
  case H          extends Building("H")
  case L          extends Building("L")
  case M          extends Building("M")
  case N          extends Building("N")
  case O          extends Building("O")
  case P          extends Building("P")
  case U          extends Building("U")

enum RoomType(val code: String):
  case Besprechungszimmer extends RoomType("BESPRECHUNGSZIMMER")
  case Dienstzimmer       extends RoomType("DIENSTZIMMER")
  case Gemeinschaftsraum  extends RoomType("GEMEINSCHAFTSRAUM")
  case Gymnastikraum      extends RoomType("GYMNASTIKRAUM")
  case Hoersaal           extends RoomType("HOERSAAL")
  case Labor              extends RoomType("LABOR")
  case Lesesaal           extends RoomType("LESESAAL")
  case PcPool             extends RoomType("PC_POOL")
  case Seminarraum        extends RoomType("SEMINARRAUM")
  case SonstigerRaum      extends RoomType("SONSTIGER_RAUM")
  case Sporthalle         extends RoomType("SPORTHALLE")
  case Terminalpool       extends RoomType("TERMINALPOOL")

/** Value type of an equipment item (cf. `Ausstattungsart.wertetyp()` in the domain model). */
enum ValueKind:
  case Count // ANZAHL  - `count` is set
  case YesNo // JA_NEIN - `count` is null, presence is sufficient

enum EquipmentType(val code: String, val valueKind: ValueKind):
  case Sitzplaetze            extends EquipmentType("SITZPLAETZE", ValueKind.Count)
  case Videobeamer            extends EquipmentType("VIDEOBEAMER", ValueKind.Count)
  case Workstation            extends EquipmentType("WORKSTATION", ValueKind.Count)
  case Kreidetafeln           extends EquipmentType("KREIDETAFELN", ValueKind.Count)
  case Whiteboard             extends EquipmentType("WHITEBOARD", ValueKind.Count)
  case Diaprojektor           extends EquipmentType("DIAPROJEKTOR", ValueKind.YesNo)
  case FunkLan                extends EquipmentType("FUNK_LAN", ValueKind.YesNo)
  case Matlab                 extends EquipmentType("MATLAB", ValueKind.YesNo)
  case MikrofonanlagePortabel extends EquipmentType("MIKROFONANLAGE_PORTABEL", ValueKind.YesNo)
  case OverheadProjektor      extends EquipmentType("OVERHEAD_PROJEKTOR", ValueKind.YesNo)
  case Standmikrofon          extends EquipmentType("STANDMIKROFON", ValueKind.YesNo)
  case Videokamera            extends EquipmentType("VIDEOKAMERA", ValueKind.YesNo)

enum LecturerStatus(val code: String):
  case Internal extends LecturerStatus("INTERN")
  case External extends LecturerStatus("EXTERN")

enum PlanStatus(val code: String):
  case InProgress      extends PlanStatus("IN_BEARBEITUNG")
  case PendingApproval extends PlanStatus("ZUR_FREIGABE")

enum CourseType(val code: String):
  case Blockveranstaltung  extends CourseType("BLOCKVERANSTALTUNG")
  case Einzelveranstaltung extends CourseType("EINZELVERANSTALTUNG")
  case Kurs                extends CourseType("KURS")
  case Praktikum           extends CourseType("PRAKTIKUM")
  case PraktischeUebung    extends CourseType("PRAKTISCHE_UEBUNG")
  case Projekt             extends CourseType("PROJEKT")
  case Projektgruppe       extends CourseType("PROJEKTGRUPPE")
  case Seminar             extends CourseType("SEMINAR")
  case Uebung              extends CourseType("UEBUNG")
  case Vorlesung           extends CourseType("VORLESUNG")
  case VorlesungUebung     extends CourseType("VORLESUNG_UEBUNG")
  case Zusatzuebung        extends CourseType("ZUSATZUEBUNG")

object CourseType:
  /** Types that are not returned without `includeHidden` (cf. `/cohorts/{id}/courses`).
    *
    * The domain model does not know thesis, tutorial and colloquium as separate cases; in
    * business terms they correspond to the formats without room binding from FR-EX-02. This
    * mapping is an assumption and still has to be confirmed.
    */
  val hidden: Set[CourseType] = Set(Projekt, Projektgruppe)

  /** Formats that can hang below a lecture as an exercise or lab.
    *
    * In the domain model `LABOR` is a room type, not a course type - the lab exercise is
    * represented by `PRAKTIKUM` or `PRAKTISCHE_UEBUNG`.
    */
  val childEligible: Set[CourseType] =
    Set(Uebung, Zusatzuebung, PraktischeUebung, Praktikum)

/** Temporal recurrence of a course. */
enum CourseKind(val code: String):
  case Weekly extends CourseKind("weekly")
  case Single extends CourseKind("single")
  case Block  extends CourseKind("block")

enum CoursePlacementStatus(val code: String):
  case Placed   extends CoursePlacementStatus("placed")
  case Open     extends CoursePlacementStatus("open")
  case Conflict extends CoursePlacementStatus("conflict")

enum RoomAvailabilityStatus(val code: String):
  case Free       extends RoomAvailabilityStatus("free")
  case Occupied   extends RoomAvailabilityStatus("occupied")
  case TooSmall   extends RoomAvailabilityStatus("too_small")
  case Unsuitable extends RoomAvailabilityStatus("unsuitable")

/** The order of the cases determines the order in `conflicts[]`. */
enum ConflictCode(val code: String):
  case LecturerUnavailable  extends ConflictCode("LECTURER_UNAVAILABLE")
  case LecturerDoubleBooked extends ConflictCode("LECTURER_DOUBLE_BOOKED")
  case CohortOverlap        extends ConflictCode("COHORT_OVERLAP")
  case RoomDoubleBooked     extends ConflictCode("ROOM_DOUBLE_BOOKED")
  case RoomTooSmall         extends ConflictCode("ROOM_TOO_SMALL")
  case RoomUnsuitable       extends ConflictCode("ROOM_UNSUITABLE")
  case NoRoom               extends ConflictCode("NO_ROOM")

/** Resolves a wire code to its enum case. */
object Codes:
  def parse[A](values: Array[A], code: A => String)(s: String): Option[A] =
    values.find(a => code(a) == s)

  val termType: String => Option[TermType]             = parse(TermType.values, _.code)
  val language: String => Option[Language]             = parse(Language.values, _.code)
  val building: String => Option[Building]             = parse(Building.values, _.code)
  val roomType: String => Option[RoomType]             = parse(RoomType.values, _.code)
  val equipmentType: String => Option[EquipmentType]   = parse(EquipmentType.values, _.code)
  val lecturerStatus: String => Option[LecturerStatus] = parse(LecturerStatus.values, _.code)
  val planStatus: String => Option[PlanStatus]         = parse(PlanStatus.values, _.code)
  val courseType: String => Option[CourseType]         = parse(CourseType.values, _.code)
  val courseKind: String => Option[CourseKind]         = parse(CourseKind.values, _.code)
  val conflictCode: String => Option[ConflictCode]     = parse(ConflictCode.values, _.code)
  val coursePlacementStatus: String => Option[CoursePlacementStatus] =
    parse(CoursePlacementStatus.values, _.code)

// ---------------------------------------------------------------- Base types

/** `day` = 0 to 4 (Mon-Fri), `slot` = 0 to 5 (08:00-09:30 to 17:30-19:00). */
final case class DaySlot(day: Int, slot: Int)

object Grid:
  val days: Int                = 5
  val slots: Int               = 6
  val totalSlots: Int          = days * slots
  val dayNames: Vector[String] = Vector("Montag", "Dienstag", "Mittwoch", "Donnerstag", "Freitag")
  val all: Vector[DaySlot] =
    (0 until days).toVector.flatMap(d => (0 until slots).map(DaySlot(d, _)))
  def validDay(d: Int): Boolean  = d >= 0 && d < days
  def validSlot(s: Int): Boolean = s >= 0 && s < slots

/** One slot corresponds to 2 SWS (90-minute block).
  *
  * This yields the 3-to-4 SWS rule from FR-SCH-04: 3 SWS occupy two slots, i.e. a time budget
  * of 4 SWS. The nominal SWS remain unchanged.
  */
object Sws:
  val perSlot: BigDecimal = BigDecimal(2)

  /** Number of sessions per parallel group: `ceil(sws / 2)`. */
  def partsPerGroup(sws: BigDecimal): Int =
    if sws <= 0 then 0 else (sws / perSlot).setScale(0, RoundingMode.CEILING).toInt

  /** Booked time budget in SWS - so 4 for 3 SWS. */
  def scheduledSws(sws: BigDecimal): BigDecimal = BigDecimal(partsPerGroup(sws)) * perSlot

// ---------------------------------------------------------------- Master data

final case class Term(
    id: String,
    kind: TermType,
    startYear: Int,
    startDate: String,
    endDate: String,
    label: String
)

/** Lecture week of a term (`/terms/{termId}/weeks`). */
final case class Week(week: Int, calendarWeek: Int, startDate: String, endDate: String)

final case class Timeslot(slot: Int, start: String, end: String)

final case class Program(id: String, name: String, abbreviation: String)

final case class RoomEquipment(kind: EquipmentType, count: Option[Int])

final case class Room(
    id: String,
    name: String,
    building: Building,
    kind: RoomType,
    equipment: List[RoomEquipment],
    managed: Boolean,
    department: Option[String]
):
  /** Capacity is not stored but derived from the `SITZPLAETZE` (seats) equipment. */
  def capacity: Int =
    equipment.collectFirst { case RoomEquipment(EquipmentType.Sitzplaetze, Some(n)) => n }
      .getOrElse(0)

  def has(e: EquipmentType): Boolean = equipment.exists(_.kind == e)

  /** Normalized search key: `O-103` becomes `o103` (FR-SF-01). */
  def normalizedKey: String = Room.normalize(name)

object Room:
  /** Removes hyphens, underscores and whitespace, then lowercases. */
  def normalize(s: String): String =
    s.filterNot(c => c == '-' || c == '_' || c.isWhitespace).toLowerCase

/** Unavailable time of a lecturer. Without a date range it applies to the whole term. */
final case class UnavailableTime(
    day: Int,
    slot: Int,
    startDate: Option[String],
    endDate: Option[String],
    reason: Option[String]
):
  def at: DaySlot = DaySlot(day, slot)

final case class Lecturer(
    id: String,
    firstName: Option[String],
    lastName: String,
    title: Option[String],
    academicDegree: Option[String],
    department: Option[String],
    status: LecturerStatus,
    unavailable: List[UnavailableTime]
):
  /** `anzeigename()` (display name) from the domain model, e.g. "Prof. Dr. Anna Müller". */
  def displayName: String =
    List(title, academicDegree, firstName, Some(lastName)).flatten.filter(_.nonEmpty).mkString(" ")

/** Assignment of a lecturer to a course (`LehrpersonZuordnung`). */
final case class LecturerAssignment(
    lecturerId: String,
    swsShare: Option[BigDecimal],
    order: Int,
    responsible: Boolean
)

// ------------------------------------------------------------- Planning data

/** Student group: study program + semester level + term. Called "Cohort" in the frontend. */
final case class Cohort(
    id: String,
    programId: String,
    semester: Int,
    termId: String,
    students: Option[Int]
)

final case class Plan(
    id: String,
    cohortId: String,
    termId: String,
    status: PlanStatus,
    updatedAt: String
)

final case class Course(
    id: String,
    number: Option[String],
    title: String,
    abbreviation: Option[String],
    courseType: CourseType,
    sws: BigDecimal,
    groups: Int,
    kind: CourseKind,
    /** Lecture weeks; empty = all weeks of the term. */
    weeks: List[Int],
    expectedParticipants: Option[Int],
    maxParticipants: Option[Int],
    language: Language,
    lecturers: List[LecturerAssignment],
    cohortIds: List[String],
    /** Link of an exercise or lab to its lecture. */
    parentId: Option[String]
):
  def partsPerGroup: Int = Sws.partsPerGroup(sws)

  /** Target number of sessions: `groups * ceil(sws / 2)`. */
  def sessionCount: Int = groups * partsPerGroup

  def responsibleLecturerId: Option[String] =
    val byOrder = lecturers.sortBy(_.order)
    byOrder.find(_.responsible).orElse(byOrder.headOption).map(_.lecturerId)

  def lecturerIds: List[String] = lecturers.map(_.lecturerId)

  def hidden: Boolean = CourseType.hidden.contains(courseType)

/** Placement of a session. `roomId = None` means scheduled but without a room (`NO_ROOM`). */
final case class Placement(day: Int, slot: Int, roomId: Option[String]):
  def at: DaySlot = DaySlot(day, slot)

/** Session: the schedulable unit.
  *
  * `group` is the parallel group (1 to `groups`), `part` is the part within the group
  * (1 to `ceil(sws / 2)`).
  */
final case class Session(
    id: String,
    courseId: String,
    group: Int,
    part: Int,
    sws: BigDecimal,
    placement: Option[Placement]
):
  def placed: Boolean = placement.isDefined

  /** Display label such as "Gr. 2 - Teil 1"; omitted when there is only one session. */
  def label(groups: Int, parts: Int): Option[String] =
    (groups > 1, parts > 1) match
      case (false, false) => None
      case (true, false)  => Some(s"Gr. $group")
      case (false, true)  => Some(s"Teil $part")
      case (true, true)   => Some(s"Gr. $group - Teil $part")

/** A conflict refers to the colliding session via `relatedSessionId`. */
final case class Conflict(code: ConflictCode, message: String, relatedSessionId: Option[String])

object Weeks:
  /** An empty week list means "all weeks", so it overlaps with everything. */
  def overlap(a: List[Int], b: List[Int]): Boolean =
    if a.isEmpty || b.isEmpty then true else a.exists(b.contains)
