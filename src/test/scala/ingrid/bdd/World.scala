package ingrid.bdd

import cats.effect.IO
import cats.effect.unsafe.implicits.global
import io.circe.Json
import io.circe.parser.parse
import org.http4s.{Headers, HttpApp, Method, Request, Status, Uri}
import org.http4s.circe.CirceEntityEncoder.given
import ingrid.Api
import ingrid.commons.{Clock, Seed, Snapshot, Store}

import java.nio.charset.StandardCharsets

/** HTTP response as seen by the step definitions. */
final case class ApiResponse(status: Status, json: Json, raw: String, bytes: Array[Byte], headers: Headers):
  def header(name: String): Option[String] =
    headers.headers.find(_.name.toString.equalsIgnoreCase(name)).map(_.value)

/** State of one Cucumber scenario.
  *
  * PicoContainer creates a new instance per scenario and injects the same instance into every step
  * definition class, so a scenario always starts from fresh demo data and scenarios cannot influence
  * each other.
  *
  * Steps may change the state before the first request (for example to add data that the demo data
  * does not contain). The store is created lazily on the first request; changes after that go
  * through the store itself.
  */
final class World:

  /** Same fixed time as the ScalaTest suites, so that `updatedAt` and `past` are deterministic. */
  var clock: Option[Clock] = Some(Clock.Fixed("2026-11-08T12:00:00+01:00", "2026-11-08"))

  private var pending: Snapshot      = Snapshot.from(Seed.load.unsafeRunSync())
  private var storeOpt: Option[Store] = None
  private var appOpt: Option[HttpApp[IO]] = None

  /** Finalizers of resources (servers, fibers) that the `After` hook releases. */
  var cleanup: List[IO[Unit]] = Nil

  var lastResponse: Option[ApiResponse] = None

  def response: ApiResponse =
    lastResponse.getOrElse(throw new AssertionError("No request has been sent in this scenario"))

  def store: Store =
    storeOpt.getOrElse {
      val created = Store.of(pending).unsafeRunSync()
      storeOpt = Some(created)
      created
    }

  /** Changes the state - before the first request directly, afterwards atomically in the store. */
  def modify(f: Snapshot => Snapshot): Unit =
    storeOpt match
      case None        => pending = f(pending)
      case Some(store) => store.mutate(s => (f(s), ())).unsafeRunSync()

  def snapshot: Snapshot = storeOpt.fold(pending)(_.read.unsafeRunSync())

  /** The API without CORS, exactly as the ScalaTest suites use it. Without a clock the API falls back
    * to its default, the system clock.
    */
  private def app: HttpApp[IO] =
    appOpt.getOrElse {
      val created = clock.fold(Api.app(store))(c => Api.app(store, c))
      appOpt = Some(created)
      created
    }

  def send(method: Method, path: String, body: Option[Json] = None): ApiResponse =
    val base = Request[IO](method, Uri.unsafeFromString(Api.basePath + path))
    val req  = body.fold(base)(b => base.withEntity(b))
    val res  = app.run(req).unsafeRunSync()
    // The bytes are kept because decoding UTF-8 text would strip the BOM of the CSV export.
    val bytes = res.body.compile.to(Array).unsafeRunSync()
    val raw   = new String(bytes, StandardCharsets.UTF_8)
    val json  = if raw.isEmpty then Json.Null else parse(raw).getOrElse(Json.fromString(raw))
    val result = ApiResponse(res.status, json, raw, bytes, res.headers)
    lastResponse = Some(result)
    result

