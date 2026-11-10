package ingrid.commons

import io.circe.{Decoder, Encoder}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}

/** Circe codecs for the domain types.
  *
  * These codecs describe the **domain shape** - exactly the shape in which the demo data is
  * stored under `resources/seed`. The wire shape of the API differs from it (nested refs,
  * derived counters, field name `type` instead of `courseType`) and is built separately.
  *
  * The enums are serialized via their `code`, not via the Scala name - this keeps the values of
  * the API specification binding.
  */
object JsonCodecs:

  // -------------------------------------------------------------- Enums

  private def codeEncoder[A](code: A => String): Encoder[A] =
    Encoder.encodeString.contramap(code)

  private def codeDecoder[A](name: String, parse: String => Option[A]): Decoder[A] =
    Decoder.decodeString.emap(s => parse(s).toRight(s"$name: unbekannter Wert '$s'"))

  given Encoder[TermType] = codeEncoder(_.code)
  given Decoder[TermType] = codeDecoder("TermType", Codes.termType)

  given Encoder[Language] = codeEncoder(_.code)
  given Decoder[Language] = codeDecoder("Language", Codes.language)

  given Encoder[Building] = codeEncoder(_.code)
  given Decoder[Building] = codeDecoder("Building", Codes.building)

  given Encoder[RoomType] = codeEncoder(_.code)
  given Decoder[RoomType] = codeDecoder("RoomType", Codes.roomType)

  given Encoder[EquipmentType] = codeEncoder(_.code)
  given Decoder[EquipmentType] = codeDecoder("EquipmentType", Codes.equipmentType)

  given Encoder[LecturerStatus] = codeEncoder(_.code)
  given Decoder[LecturerStatus] = codeDecoder("LecturerStatus", Codes.lecturerStatus)

  given Encoder[PlanStatus] = codeEncoder(_.code)
  given Decoder[PlanStatus] = codeDecoder("PlanStatus", Codes.planStatus)

  given Encoder[CourseType] = codeEncoder(_.code)
  given Decoder[CourseType] = codeDecoder("CourseType", Codes.courseType)

  given Encoder[CourseKind] = codeEncoder(_.code)
  given Decoder[CourseKind] = codeDecoder("CourseKind", Codes.courseKind)

  given Encoder[CoursePlacementStatus] = codeEncoder(_.code)
  given Decoder[CoursePlacementStatus] =
    codeDecoder("CoursePlacementStatus", Codes.coursePlacementStatus)

  given Encoder[RoomAvailabilityStatus] = codeEncoder(_.code)
  given Decoder[RoomAvailabilityStatus] =
    codeDecoder("RoomAvailabilityStatus", Codes.parse(RoomAvailabilityStatus.values, _.code))

  given Encoder[ConflictCode] = codeEncoder(_.code)
  given Decoder[ConflictCode] = codeDecoder("ConflictCode", Codes.conflictCode)

  // -------------------------------------------------------------- Base types

  given Encoder[DaySlot] = deriveEncoder
  given Decoder[DaySlot] = deriveDecoder

  given Encoder[Timeslot] = deriveEncoder
  given Decoder[Timeslot] = deriveDecoder

  given Encoder[Week] = deriveEncoder
  given Decoder[Week] = deriveDecoder

  given Encoder[Term] = deriveEncoder
  given Decoder[Term] = deriveDecoder

  given Encoder[Program] = deriveEncoder
  given Decoder[Program] = deriveDecoder

  given Encoder[RoomEquipment] = deriveEncoder
  given Decoder[RoomEquipment] = deriveDecoder

  given Encoder[Room] = deriveEncoder
  given Decoder[Room] = deriveDecoder

  given Encoder[UnavailableTime] = deriveEncoder
  given Decoder[UnavailableTime] = deriveDecoder

  given Encoder[Lecturer] = deriveEncoder
  given Decoder[Lecturer] = deriveDecoder

  given Encoder[LecturerAssignment] = deriveEncoder
  given Decoder[LecturerAssignment] = deriveDecoder

  given Encoder[Cohort] = deriveEncoder
  given Decoder[Cohort] = deriveDecoder

  given Encoder[Plan] = deriveEncoder
  given Decoder[Plan] = deriveDecoder

  given Encoder[Course] = deriveEncoder
  given Decoder[Course] = deriveDecoder

  given Encoder[Placement] = deriveEncoder
  given Decoder[Placement] = deriveDecoder

  given Encoder[Session] = deriveEncoder
  given Decoder[Session] = deriveDecoder

  given Encoder[Conflict] = deriveEncoder
  given Decoder[Conflict] = deriveDecoder
