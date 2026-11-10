package ingrid.bdd

import cats.effect.{FiberIO, IO}
import cats.effect.unsafe.implicits.global
import com.comcast.ip4s.{Port, host}
import io.circe.Json
import io.circe.parser.parse
import io.cucumber.scala.{EN, ScalaDsl}
import org.http4s.{Header, Method, Request, Uri}
import org.http4s.ember.client.EmberClientBuilder
import org.scalatest.matchers.should.Matchers
import org.typelevel.ci.CIString
import ingrid.Main
import ingrid.commons.Store

import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import scala.concurrent.duration.*

/** Steps that start the real HTTP server and check its configuration from the environment. */
final class ServerSteps(world: World) extends ScalaDsl with EN with Matchers:

  private var baseUri: Option[Uri]          = None
  private var entryPoint: Option[FiberIO[?]] = None

  After {
    world.cleanup.foreach(_.attempt.unsafeRunSync())
    world.cleanup = Nil
  }

  // ------------------------------------------------------------------ Starting the server

  Given("""the backend server is running on a free local port""") { () =>
    val (server, release) =
      Main.server(world.store, host"127.0.0.1", Port.fromInt(0).get).allocated.unsafeRunSync()
    world.cleanup = release :: world.cleanup
    baseUri = Some(server.baseUri)
  }

  When("""the backend is started through its entry point on a free port""") { () =>
    val port  = freePort()
    val env   = Map("INGRID_HOST" -> "127.0.0.1", "INGRID_PORT" -> port.toString)
    val fiber = Main.serveForever(env).start.unsafeRunSync()
    entryPoint = Some(fiber)
    world.cleanup = fiber.cancel :: world.cleanup
    baseUri = Some(Uri.unsafeFromString(s"http://127.0.0.1:$port/"))
    // Loading the demo data and binding take a moment; wait until the server answers.
    waitUntilReachable()
  }

  When("""a browser from {string} requests {string}""") { (origin: String, path: String) =>
    val uri = base.withPath(Uri.Path.unsafeFromString(ingrid.Api.basePath + path))
    world.lastResponse = Some(request(uri, Some(origin)).unsafeRunSync())
  }

  Then("""the backend keeps running until it is stopped""") { () =>
    val fiber = entryPoint.getOrElse(fail("The entry point was not started"))
    // `serveForever` never completes on its own; joining it must therefore run into the timeout.
    fiber.join.timeout(300.millis).attempt.unsafeRunSync().isLeft shouldBe true
  }

  Then("""the demo data is loaded into a new store""") { () =>
    Store.seeded.flatMap(_.read).unsafeRunSync().courses should not be empty
  }

  // ------------------------------------------------------------------ Configuration

  Then("""without INGRID_PORT the server listens on port {int}""") { (port: Int) =>
    Main.portFrom(Map.empty) shouldBe Port.fromInt(port).get
  }

  Then("""INGRID_PORT {string} makes the server listen on port {int}""") { (raw: String, port: Int) =>
    Main.portFrom(Map("INGRID_PORT" -> raw)) shouldBe Port.fromInt(port).get
  }

  Then("""INGRID_PORT {string} is rejected with {string}""") { (raw: String, text: String) =>
    val error = the[IllegalArgumentException] thrownBy Main.portFrom(Map("INGRID_PORT" -> raw))
    error.getMessage should include(text)
  }

  Then("""without INGRID_HOST the server binds to {string}""") { (address: String) =>
    Main.hostFrom(Map.empty).toString shouldBe address
  }

  Then("""INGRID_HOST {string} makes the server bind to {string}""") { (raw: String, address: String) =>
    Main.hostFrom(Map("INGRID_HOST" -> raw)).toString shouldBe address
  }

  Then("""INGRID_HOST {string} is rejected with {string}""") { (raw: String, text: String) =>
    val error = the[IllegalArgumentException] thrownBy Main.hostFrom(Map("INGRID_HOST" -> raw))
    error.getMessage should include(text)
  }

  // ------------------------------------------------------------------ Helpers

  private def base: Uri = baseUri.getOrElse(fail("No server has been started in this scenario"))

  private def request(uri: Uri, origin: Option[String]): IO[ApiResponse] =
    val headers = origin.toList.map(o => Header.Raw(CIString("Origin"), o))
    EmberClientBuilder.default[IO].build.use { client =>
      client.run(Request[IO](Method.GET, uri).putHeaders(headers)).use { res =>
        res.body.compile.to(Array).map { bytes =>
          val raw = new String(bytes, StandardCharsets.UTF_8)
          ApiResponse(res.status, parse(raw).getOrElse(Json.fromString(raw)), raw, bytes, res.headers)
        }
      }
    }

  private def waitUntilReachable(): Unit =
    val probe = base.withPath(Uri.Path.unsafeFromString(ingrid.Api.basePath + "/terms"))
    val attempt = request(probe, None).map(_.status.isSuccess).handleError(_ => false)
    (attempt <* IO.sleep(100.millis)).iterateUntil(identity).timeout(30.seconds).unsafeRunSync()

  private def freePort(): Int =
    val socket = new ServerSocket(0)
    try socket.getLocalPort
    finally socket.close()
