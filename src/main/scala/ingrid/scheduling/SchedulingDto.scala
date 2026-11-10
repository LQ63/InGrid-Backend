package ingrid.scheduling

import io.circe.{Decoder, Encoder}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import ingrid.commons.*

/** Request to schedule a session.
  *
  * Without `roomId` the server chooses the smallest suitable free room.
  */
final case class PlacementRequest(day: Int, slot: Int, roomId: Option[String])
object PlacementRequest:
  given Decoder[PlacementRequest] = deriveDecoder

final case class PlacementCheckRequest(sessionId: String, termId: String)
object PlacementCheckRequest:
  given Decoder[PlacementCheckRequest] = deriveDecoder

/** Result of the green/red preview for exactly one day/slot. */
final case class PlacementCheckResult(
    day: Int,
    slot: Int,
    suggestedRoomId: Option[String],
    conflicts: List[Conflict]
)
object PlacementCheckResult:
  import JsonCodecs.given
  given Encoder[PlacementCheckResult] = deriveEncoder
