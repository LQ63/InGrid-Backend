package ingrid.courses

import io.circe.Decoder
import io.circe.generic.semiauto.deriveDecoder
import ingrid.commons.*

/** Request DTOs of the "courses" slice.
  *
  * The response shapes live as a projection in the scheduling slice because their content comes
  * from scheduling.
  */

final case class CourseCreate(
    title: String,
    abbreviation: Option[String],
    `type`: CourseType,
    lecturerId: Option[String],
    cohortId: String,
    expectedParticipants: Option[Int],
    sws: Option[BigDecimal],
    groups: Option[Int],
    kind: Option[CourseKind],
    weeks: Option[List[Int]],
    parentId: Option[String]
)
object CourseCreate:
  import JsonCodecs.given
  given Decoder[CourseCreate] = deriveDecoder

final case class CourseUpdate(
    sws: Option[BigDecimal],
    groups: Option[Int],
    kind: Option[CourseKind],
    weeks: Option[List[Int]],
    /** `null` removes the link - hence doubly optional. */
    parentId: Option[Option[String]]
)
object CourseUpdate:
  import JsonCodecs.given

  /** Custom decoder because `"parentId": null` and a missing `parentId` have **different**
    * meanings: remove the link versus leave it unchanged. A derived decoder would turn both
    * into `None`.
    */
  given Decoder[CourseUpdate] = Decoder.instance { c =>
    val parent = c.downField("parentId")
    for
      sws      <- c.get[Option[BigDecimal]]("sws")
      groups   <- c.get[Option[Int]]("groups")
      kind     <- c.get[Option[CourseKind]]("kind")
      weeks    <- c.get[Option[List[Int]]]("weeks")
      parentId <- if parent.succeeded then parent.as[Option[String]].map(Some(_)) else Right(None)
    yield CourseUpdate(sws, groups, kind, weeks, parentId)
  }

  val empty: CourseUpdate = CourseUpdate(None, None, None, None, None)

final case class CourseChildCreate(
    `type`: CourseType,
    lecturerId: Option[String],
    sws: Option[BigDecimal],
    groups: Option[Int]
)
object CourseChildCreate:
  import JsonCodecs.given
  given Decoder[CourseChildCreate] = deriveDecoder
