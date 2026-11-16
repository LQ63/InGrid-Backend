package ingrid.persistence

import doobie.Meta
import ingrid.commons.*

/** A stored value that does not belong to any known enum case. */
final case class RowError(message: String) extends RuntimeException(message)

/** Column mappings for the domain enums.
  *
  * The enums are stored as the `code` of the API specification, exactly like in the JSON codecs
  * (`JsonCodecs`) - not as the Scala case name. A column constraint cannot express the value set,
  * so an unknown code fails the read loudly instead of being silently dropped.
  */
private[persistence] object Rows:

  private def codeMeta[A](name: String, code: A => String, parse: String => Option[A]): Meta[A] =
    Meta[String].timap[A](s => parse(s).getOrElse(throw RowError(s"$name: unbekannter Wert '$s'")))(code)

  given Meta[TermType]       = codeMeta[TermType]("TermType", _.code, Codes.termType)
  given Meta[Language]       = codeMeta[Language]("Language", _.code, Codes.language)
  given Meta[Building]       = codeMeta[Building]("Building", _.code, Codes.building)
  given Meta[RoomType]       = codeMeta[RoomType]("RoomType", _.code, Codes.roomType)
  given Meta[EquipmentType]  = codeMeta[EquipmentType]("EquipmentType", _.code, Codes.equipmentType)
  given Meta[LecturerStatus] = codeMeta[LecturerStatus]("LecturerStatus", _.code, Codes.lecturerStatus)
  given Meta[PlanStatus]     = codeMeta[PlanStatus]("PlanStatus", _.code, Codes.planStatus)
  given Meta[CourseType]     = codeMeta[CourseType]("CourseType", _.code, Codes.courseType)
  given Meta[CourseKind]     = codeMeta[CourseKind]("CourseKind", _.code, Codes.courseKind)
