package ingrid.scheduling

import cats.effect.IO
import org.http4s.HttpRoutes
import org.http4s.circe.CirceEntityDecoder.given
import org.http4s.circe.CirceEntityEncoder.given
import org.http4s.dsl.io.*

/** Slice "sessions & scheduling": schedule, unschedule and the preview while dragging. */
final class SchedulingRoutes(service: SchedulingService):

  val routes: HttpRoutes[IO] = HttpRoutes.of[IO] {

    case req @ PUT -> Root / "sessions" / sessionId / "placement" =>
      req.as[PlacementRequest].flatMap(body => service.place(sessionId, body).flatMap(Ok(_)))

    case DELETE -> Root / "sessions" / sessionId / "placement" =>
      service.unplace(sessionId).flatMap(_ => NoContent())

    case req @ POST -> Root / "placement-check" =>
      req.as[PlacementCheckRequest].flatMap(body => service.check(body).flatMap(Ok(_)))
  }
