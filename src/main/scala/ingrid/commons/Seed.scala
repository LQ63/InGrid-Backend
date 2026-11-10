package ingrid.commons

import cats.effect.IO
import io.circe.{CursorOp, Decoder, Encoder}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.parser.parse

import java.nio.charset.StandardCharsets
import scala.util.Using

/** The demo data in domain shape, exactly as stored under `resources/seed`.
  *
  * Derived values (`capacity`, `usedSlots`, `placedCount`, `eventCount`, `conflictCount`,
  * `planId`) are deliberately **not** part of the data - they are computed on every read.
  * `weeks` is stored per term ID.
  */
final case class SeedData(
    terms: List[Term],
    weeks: Map[String, List[Week]],
    timeslots: List[Timeslot],
    programs: List[Program],
    rooms: List[Room],
    lecturers: List[Lecturer],
    cohorts: List[Cohort],
    plans: List[Plan],
    courses: List[Course],
    sessions: List[Session]
)

/** Error while loading or checking the demo data. */
final case class SeedError(message: String) extends RuntimeException(message)

object Seed:

  val resourcePath: String = "/seed/demodata-v3.json"

  import JsonCodecs.given
  given Decoder[SeedData] = deriveDecoder
  given Encoder[SeedData] = deriveEncoder

  /** Loads the demo data and aborts if it is incomplete or inconsistent. */
  def load: IO[SeedData] = loadFrom(resourcePath)

  def loadFrom(path: String): IO[SeedData] =
    for
      raw  <- readResource(path)
      data <- IO.fromEither(decode(path, raw))
      _    <- IO.fromEither(checked(data))
    yield data

  /** Pure decoding without checks - for tests that deliberately feed in broken data. */
  def decode(path: String, raw: String): Either[SeedError, SeedData] =
    for
      json <- parse(raw).left.map(e => SeedError(s"$path ist kein gültiges JSON: ${e.message}"))
      data <- json
        .as[SeedData]
        .left
        .map { e =>
          val at = CursorOp.opsToPath(e.history)
          SeedError(s"$path passt nicht zum Schema: ${e.message} (bei '$at')")
        }
    yield data

  def checked(data: SeedData): Either[SeedError, SeedData] =
    validate(data) match
      case Nil  => Right(data)
      case errs => Left(SeedError(s"Demodaten sind widersprüchlich:${errs.map("\n  - " + _).mkString}"))

  /** Referential integrity and the invariants from the domain model.
    *
    * Better to fail at startup than to keep running with silent gaps: an unknown `roomId` would
    * otherwise only show up later as an empty field in a route.
    */
  def validate(data: SeedData): List[String] =
    val termIds    = data.terms.map(_.id).toSet
    val programIds = data.programs.map(_.id).toSet
    val roomIds    = data.rooms.map(_.id).toSet
    val lecturerIds = data.lecturers.map(_.id).toSet
    val cohortIds  = data.cohorts.map(_.id).toSet
    val courseIds  = data.courses.map(_.id).toSet

    val duplicates = List(
      dup("Term", data.terms.map(_.id)),
      dup("Program", data.programs.map(_.id)),
      dup("Room", data.rooms.map(_.id)),
      dup("Lecturer", data.lecturers.map(_.id)),
      dup("Cohort", data.cohorts.map(_.id)),
      dup("Plan", data.plans.map(_.id)),
      dup("Course", data.courses.map(_.id)),
      dup("Session", data.sessions.map(_.id))
    ).flatten

    val weekErrors = data.weeks.toList.flatMap { (termId, ws) =>
      val unknown = Option.when(!termIds.contains(termId))(s"weeks: unbekannte termId '$termId'")
      val numbering = Option.when(ws.map(_.week) != (1 to ws.size).toList)(
        s"weeks['$termId']: Wochennummern sind nicht 1..${ws.size}"
      )
      unknown.toList ++ numbering.toList
    }

    val roomErrors = data.rooms.flatMap { r =>
      val seats = r.equipment.filter(_.kind == EquipmentType.Sitzplaetze)
      val seatError =
        if seats.isEmpty then Some(s"Room '${r.id}': ohne SITZPLAETZE wäre capacity 0")
        else if seats.exists(_.count.isEmpty) then Some(s"Room '${r.id}': SITZPLAETZE ohne count")
        else None
      val countErrors = r.equipment.collect {
        case e if e.kind.valueKind == ValueKind.Count && e.count.isEmpty =>
          s"Room '${r.id}': ${e.kind.code} erwartet eine Anzahl"
        case e if e.kind.valueKind == ValueKind.YesNo && e.count.isDefined =>
          s"Room '${r.id}': ${e.kind.code} ist JA_NEIN, darf keine Anzahl haben"
      }
      seatError.toList ++ countErrors
    }

    val cohortErrors = data.cohorts.flatMap { c =>
      ref("Cohort", c.id, "programId", c.programId, programIds) ++
        ref("Cohort", c.id, "termId", c.termId, termIds)
    }

    val planErrors = data.plans.flatMap { p =>
      ref("Plan", p.id, "cohortId", p.cohortId, cohortIds) ++
        ref("Plan", p.id, "termId", p.termId, termIds)
    }

    val courseErrors = data.courses.flatMap { c =>
      val lecRefs = c.lecturers.flatMap(a =>
        ref("Course", c.id, "lecturerId", a.lecturerId, lecturerIds)
      )
      val cohortRefs = c.cohortIds.flatMap(id => ref("Course", c.id, "cohortId", id, cohortIds))
      val parentRefs = c.parentId.toList.flatMap(id => ref("Course", c.id, "parentId", id, courseIds))
      val selfParent = Option.when(c.parentId.contains(c.id))(
        s"Course '${c.id}': parentId zeigt auf sich selbst"
      )
      val responsible = c.lecturers.count(_.responsible)
      val respError = Option.when(c.lecturers.nonEmpty && responsible != 1)(
        s"Course '${c.id}': $responsible verantwortliche Lehrpersonen, erwartet genau 1"
      )
      val groupError = Option.when(c.groups < 1)(s"Course '${c.id}': groups=${c.groups} < 1")
      val swsError   = Option.when(c.sws <= 0)(s"Course '${c.id}': sws=${c.sws} <= 0")
      val weekError  = Option.when(c.weeks.exists(_ < 1))(
        s"Course '${c.id}': Wochennummern müssen >= 1 sein"
      )
      lecRefs ++ cohortRefs ++ parentRefs ++ selfParent.toList ++ respError.toList ++
        groupError.toList ++ swsError.toList ++ weekError.toList
    }

    val byCourse = data.sessions.groupBy(_.courseId)
    val sessionCountErrors = data.courses.flatMap { c =>
      val actual = byCourse.getOrElse(c.id, Nil)
      val countError = Option.when(actual.size != c.sessionCount)(
        s"Course '${c.id}': ${actual.size} Termine, erwartet ${c.sessionCount} " +
          s"(groups=${c.groups}, sws=${c.sws})"
      )
      // The parts of a group must add up exactly to the nominal SWS.
      val firstGroup = actual.filter(_.group == 1).map(_.sws).sum
      val swsError = Option.when(actual.nonEmpty && firstGroup != c.sws)(
        s"Course '${c.id}': Teile summieren auf $firstGroup SWS, nominal ${c.sws}"
      )
      countError.toList ++ swsError.toList
    }

    val sessionErrors = data.sessions.flatMap { s =>
      val courseRef = ref("Session", s.id, "courseId", s.courseId, courseIds)
      val placementErrors = s.placement.toList.flatMap { p =>
        val roomRef = p.roomId.toList.flatMap(id => ref("Session", s.id, "roomId", id, roomIds))
        val dayError  = Option.when(!Grid.validDay(p.day))(s"Session '${s.id}': day=${p.day} ausserhalb 0..4")
        val slotError = Option.when(!Grid.validSlot(p.slot))(s"Session '${s.id}': slot=${p.slot} ausserhalb 0..5")
        roomRef ++ dayError.toList ++ slotError.toList
      }
      val groupError = Option.when(s.group < 1)(s"Session '${s.id}': group=${s.group} < 1")
      val partError  = Option.when(s.part < 1)(s"Session '${s.id}': part=${s.part} < 1")
      courseRef ++ placementErrors ++ groupError.toList ++ partError.toList
    }

    duplicates ++ weekErrors ++ roomErrors ++ cohortErrors ++ planErrors ++
      courseErrors ++ sessionCountErrors ++ sessionErrors

  private def dup(what: String, ids: List[String]): Option[String] =
    val doubled = ids.groupBy(identity).collect { case (id, xs) if xs.size > 1 => id }.toList.sorted
    Option.when(doubled.nonEmpty)(s"$what: doppelte IDs ${doubled.mkString(", ")}")

  private def ref(
      what: String,
      id: String,
      field: String,
      value: String,
      known: Set[String]
  ): List[String] =
    if known.contains(value) then Nil
    else List(s"$what '$id': $field '$value' ist unbekannt")

  private def readResource(path: String): IO[String] =
    IO(Option(getClass.getResourceAsStream(path))).flatMap {
      case None => IO.raiseError(SeedError(s"Demodaten nicht gefunden: $path"))
      case Some(stream) =>
        IO.fromTry(Using(stream)(s => new String(s.readAllBytes(), StandardCharsets.UTF_8)))
    }
