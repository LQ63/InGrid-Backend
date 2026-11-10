package ingrid.http

import cats.data.{NonEmptyList, Validated, ValidatedNel}
import org.http4s.{ParseFailure, QueryParamDecoder}
import org.http4s.dsl.impl.{
  OptionalMultiQueryParamDecoderMatcher,
  OptionalQueryParamDecoderMatcher,
  OptionalValidatingQueryParamDecoderMatcher
}
import ingrid.commons.*

/** Query parameters of the API.
  *
  * Values that can fail (numbers, enums, flags) are read in a *validating* way. Otherwise an
  * invalid value would make the route not match and the response would be a misleading 404 -
  * the correct answer is 400.
  */
object Params:

  private def coded[A](parse: String => Option[A]): QueryParamDecoder[A] =
    QueryParamDecoder[String].emap(s => parse(s).toRight(ParseFailure(s, s)))

  private given QueryParamDecoder[Building]      = coded(Codes.building)
  private given QueryParamDecoder[RoomType]      = coded(Codes.roomType)
  private given QueryParamDecoder[EquipmentType] = coded(Codes.equipmentType)
  private given QueryParamDecoder[CourseType]    = coded(Codes.courseType)
  private given QueryParamDecoder[PlanStatus]    = coded(Codes.planStatus)
  private given QueryParamDecoder[CoursePlacementStatus] = coded(Codes.coursePlacementStatus)

  /** Optional parameter: if it is missing that is fine; if it is invalid it is a 400. */
  def opt[A](value: Option[ValidatedNel[ParseFailure, A]], name: String): Option[A] =
    value match
      case None                          => None
      case Some(Validated.Valid(a))      => Some(a)
      case Some(Validated.Invalid(errs)) => throw ApiError.badRequest(message(name, errs))

  /** Required parameter: if it is missing or invalid it is a 400. */
  def required[A](value: Option[ValidatedNel[ParseFailure, A]], name: String): A =
    value match
      case None                          => throw ApiError.badRequest(s"Parameter $name fehlt")
      case Some(Validated.Valid(a))      => a
      case Some(Validated.Invalid(errs)) => throw ApiError.badRequest(message(name, errs))

  def required(value: Option[String], name: String): String =
    value.getOrElse(throw ApiError.badRequest(s"Parameter $name fehlt"))

  /** Flag with default value `false`. */
  def flag(value: Option[ValidatedNel[ParseFailure, Boolean]], name: String): Boolean =
    opt(value, name).getOrElse(false)

  /** Repeated parameter; if it is missing the list is empty. */
  def multi[A](value: ValidatedNel[ParseFailure, List[A]], name: String): List[A] =
    value match
      case Validated.Valid(as)   => as
      case Validated.Invalid(errs) => throw ApiError.badRequest(message(name, errs))

  private def message(name: String, errs: NonEmptyList[ParseFailure]): String =
    s"Ungültiger Wert für $name: ${errs.head.sanitized}"

  // Free text and IDs - cannot fail while reading.
  object QParam          extends OptionalQueryParamDecoderMatcher[String]("q")
  object TermIdParam     extends OptionalQueryParamDecoderMatcher[String]("termId")
  object ProgramIdParam  extends OptionalQueryParamDecoderMatcher[String]("programId")
  object LecturerIdParam extends OptionalQueryParamDecoderMatcher[String]("lecturerId")
  object CohortIdParam   extends OptionalQueryParamDecoderMatcher[String]("cohortId")
  object SessionIdParam  extends OptionalQueryParamDecoderMatcher[String]("sessionId")

  // Numbers - invalid values must lead to 400.
  object MinCapacityParam extends OptionalValidatingQueryParamDecoderMatcher[Int]("minCapacity")
  object SemesterParam    extends OptionalValidatingQueryParamDecoderMatcher[Int]("semester")
  object DayParam         extends OptionalValidatingQueryParamDecoderMatcher[Int]("day")
  object SlotParam        extends OptionalValidatingQueryParamDecoderMatcher[Int]("slot")
  object FreeDayParam     extends OptionalValidatingQueryParamDecoderMatcher[Int]("freeDay")
  object FreeSlotParam    extends OptionalValidatingQueryParamDecoderMatcher[Int]("freeSlot")
  object WeekParam        extends OptionalValidatingQueryParamDecoderMatcher[Int]("week")

  // Flags
  object TreeParam    extends OptionalValidatingQueryParamDecoderMatcher[Boolean]("tree")
  object HiddenParam  extends OptionalValidatingQueryParamDecoderMatcher[Boolean]("includeHidden")
  object PastParam    extends OptionalValidatingQueryParamDecoderMatcher[Boolean]("past")
  object CascadeParam extends OptionalValidatingQueryParamDecoderMatcher[Boolean]("cascade")
  object UnsuitableParam
      extends OptionalValidatingQueryParamDecoderMatcher[Boolean]("includeUnsuitable")

  // Enums
  object BuildingParam    extends OptionalValidatingQueryParamDecoderMatcher[Building]("building")
  object CourseTypeParam  extends OptionalValidatingQueryParamDecoderMatcher[CourseType]("type")
  object PlanStatusParam  extends OptionalValidatingQueryParamDecoderMatcher[PlanStatus]("status")
  object CourseStatusParam
      extends OptionalValidatingQueryParamDecoderMatcher[CoursePlacementStatus]("status")

  // Repeated parameters of the room list
  object RoomTypesParam  extends OptionalMultiQueryParamDecoderMatcher[RoomType]("type[]")
  object FeaturesParam   extends OptionalMultiQueryParamDecoderMatcher[EquipmentType]("feature[]")
