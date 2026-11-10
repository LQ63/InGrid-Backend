package ingrid.support

import cats.effect.IO
import cats.effect.unsafe.implicits.global
import io.circe.Json
import io.circe.parser.parse
import io.circe.syntax.*
import org.http4s.*
import org.http4s.circe.CirceEntityEncoder.given
import org.scalatest.{EitherValues, OptionValues}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import ingrid.Api
import ingrid.commons.{Clock, Seed, Snapshot, Store}

/** Base for tests against the complete API.
  *
  * Every test gets a store freshly filled from the demo data via [[withApi]], so that writing
  * tests do not influence each other.
  */
trait ApiSpec extends AnyWordSpec with Matchers with OptionValues with EitherValues:

  /** Fixed time so that `updatedAt` and the reference date for `past` stay deterministic. */
  val clock: Clock = Clock.Fixed("2026-11-08T12:00:00+01:00", "2026-11-08")

  final case class Res(status: Status, json: Json, raw: String, bytes: Array[Byte], headers: Headers):
    def header(name: String): Option[String] =
      headers.headers.find(_.name.toString.equalsIgnoreCase(name)).map(_.value)

    def int(field: String): Int    = json.hcursor.get[Int](field).fold(throw _, identity)
    def str(field: String): String = json.hcursor.get[String](field).fold(throw _, identity)
    def opt(field: String): Json   = json.hcursor.downField(field).focus.getOrElse(Json.Null)
    def items: Vector[Json]        = json.asArray.getOrElse(throw new AssertionError(s"Array expected: $json"))
    def size: Int                  = items.size
    def ids: Vector[String]        = strings("id")
    def strings(field: String): Vector[String] =
      items.map(_.hcursor.get[String](field).fold(throw _, identity))
    def codes: Vector[String] =
      opt("conflicts").asArray.getOrElse(Vector.empty).map(_.hcursor.get[String]("code").fold(throw _, identity))

  final class Api4Test(app: HttpApp[IO]):
    def get(path: String): Res              = run(Method.GET, path, None)
    def delete(path: String): Res           = run(Method.DELETE, path, None)
    def post(path: String, body: Json): Res  = run(Method.POST, path, Some(body))
    def put(path: String, body: Json): Res   = run(Method.PUT, path, Some(body))
    def patch(path: String, body: Json): Res = run(Method.PATCH, path, Some(body))

    private def run(method: Method, path: String, body: Option[Json]): Res =
      val base = Request[IO](method, uri(path))
      exec(body.fold(base)(b => base.withEntity(b)))

    private def exec(req: Request[IO]): Res =
      val res = app.run(req).unsafeRunSync()
      // The bytes are kept because `bodyText` strips a leading BOM while decoding UTF-8 - but
      // the CSV export has to be checked for exactly that.
      val bytes = res.body.compile.to(Array).unsafeRunSync()
      val raw   = new String(bytes, java.nio.charset.StandardCharsets.UTF_8)
      val json =
        if raw.isEmpty then Json.Null
        else parse(raw).getOrElse(Json.fromString(raw))
      Res(res.status, json, raw, bytes, res.headers)

    private def uri(path: String): Uri = Uri.unsafeFromString(Api.basePath + path)

  private def freshSnapshot: Snapshot = Snapshot.from(Seed.load.unsafeRunSync())

  def withApi[A](f: Api4Test => A): A =
    val store = Store.of(freshSnapshot).unsafeRunSync()
    f(new Api4Test(Api.app(store, clock)))

  /** For tests that additionally look at the state directly. */
  def withStore[A](f: (Store, Api4Test) => A): A =
    val store = Store.of(freshSnapshot).unsafeRunSync()
    f(store, new Api4Test(Api.app(store, clock)))

  def snapshot: Snapshot = freshSnapshot

  def jsonOf(fields: (String, Json)*): Json = Json.obj(fields*)

  extension (s: String) def j: Json  = s.asJson
  extension (i: Int) def j: Json     = i.asJson
  extension (b: Boolean) def j: Json = b.asJson
