package ingrid.masterdata

import cats.effect.IO
import io.circe.Encoder
import io.circe.generic.semiauto.deriveEncoder
import org.http4s.HttpRoutes
import org.http4s.circe.CirceEntityEncoder.given
import org.http4s.dsl.io.*
import ingrid.commons.*
import ingrid.commons.JsonCodecs.given
import ingrid.http.Params.*
import ingrid.scheduling.Projections

final case class StatsDto(rooms: Int, lecturers: Int, cohorts: Int, plansInProgress: Int)
object StatsDto:
  given Encoder[StatsDto] = deriveEncoder

/** Slice "master data": terms, lecture weeks, time grid and the numbers on the start page. */
final class MasterDataRoutes(store: Store):

  val routes: HttpRoutes[IO] = HttpRoutes.of[IO] {

    case GET -> Root / "terms" =>
      store.query(_.terms.map(TermDto.of)).flatMap(Ok(_))

    case GET -> Root / "terms" / termId / "weeks" =>
      store
        .query { s =>
          s.requireTerm(termId)
          s.weeksOf(termId)
        }
        .flatMap(Ok(_))

    case GET -> Root / "timeslots" =>
      store.query(_.timeslots).flatMap(Ok(_))

    case GET -> Root / "stats" :? TermIdParam(termId) =>
      store
        .query { s =>
          termId.foreach(s.requireTerm)
          val (rooms, lecturers, cohorts, plans) = Projections.stats(s, termId)
          StatsDto(rooms, lecturers, cohorts, plans)
        }
        .flatMap(Ok(_))
  }
