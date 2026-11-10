package ingrid

import cats.effect.IO
import cats.syntax.semigroupk.*
import org.http4s.{HttpApp, HttpRoutes}
import org.http4s.server.Router
import ingrid.cohorts.CohortRoutes
import ingrid.commons.{Clock, Store}
import ingrid.courses.CourseRoutes
import ingrid.http.Responses
import ingrid.lecturers.LecturerRoutes
import ingrid.masterdata.MasterDataRoutes
import ingrid.plans.PlanRoutes
import ingrid.rooms.RoomRoutes
import ingrid.scheduling.{SchedulingRoutes, SchedulingService}

/** Composition of all slices into the API under `/api/v1`.
  *
  * The composition root deliberately lives at application level and **not** in `ingrid.http`:
  * the slices use `http` (parameters, error mapping), so `http` must not know the slices.
  * Otherwise there would be a package cycle, which ADR-0005 explicitly rules out.
  */
object Api:

  val basePath: String = "/api/v1"

  def routes(store: Store, clock: Clock = Clock.System): HttpRoutes[IO] =
    List(
      new MasterDataRoutes(store).routes,
      new RoomRoutes(store).routes,
      new LecturerRoutes(store).routes,
      new CohortRoutes(store).routes,
      new PlanRoutes(store, clock).routes,
      new CourseRoutes(store).routes,
      new SchedulingRoutes(new SchedulingService(store)).routes
    ).reduce(_ <+> _)

  /** Routed tree without CORS - also used this way in tests. */
  def app(store: Store, clock: Clock = Clock.System): HttpApp[IO] =
    Responses.toApp(Router(basePath -> routes(store, clock)))
