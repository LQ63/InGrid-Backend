package ingrid

import cats.effect.{ExitCode, IO, IOApp, Resource}
import com.comcast.ip4s.{Host, Port, host, port}
import org.http4s.ember.server.EmberServerBuilder
import org.http4s.server.{Router, Server}
import org.http4s.server.middleware.CORS
import org.slf4j.LoggerFactory
import ingrid.commons.Store
import ingrid.http.Responses

/** Entry point of the prototype backend. Base URL `/api/v1`. */
object Main extends IOApp:

  private val log = LoggerFactory.getLogger(getClass)

  override def run(args: List[String]): IO[ExitCode] = serveForever(sys.env)

  /** Loads the demo data and serves requests until the process is terminated.
    *
    * The environment is passed in instead of being read directly, so that startup stays testable.
    */
  def serveForever(env: Map[String, String]): IO[ExitCode] =
    for
      store <- Store.seeded
      _     <- IO(log.info("Demodaten geladen"))
      code <- server(store, hostFrom(env), portFrom(env)).use { running =>
        IO(log.info(s"INgrid-Backend erreichbar unter ${running.baseUri}api/v1")) *>
          IO.never.as(ExitCode.Success)
      }
    yield code

  /** The runnable server - started the same way in tests. */
  def server(store: Store, bindHost: Host, bindPort: Port): Resource[IO, Server] =
    EmberServerBuilder
      .default[IO]
      .withHost(bindHost)
      .withPort(bindPort)
      .withHttpApp(app(store))
      .build

  /** CORS is open because the Angular frontend runs on a different port in the prototype. */
  private def app(store: Store) =
    Responses.toApp(CORS.policy.withAllowOriginAll(Router(Api.basePath -> Api.routes(store))))

  val defaultPort: Port = port"8080"
  val defaultHost: Host = host"0.0.0.0"

  /** `INGRID_PORT`, otherwise 8080. A value that is set but invalid is an error - silently falling
    * back to the default would hide the misconfiguration.
    */
  def portFrom(env: Map[String, String]): Port =
    env.get("INGRID_PORT").fold(defaultPort) { raw =>
      Port.fromString(raw).getOrElse(configError("INGRID_PORT", raw, "Port 0–65535"))
    }

  /** `INGRID_HOST`, otherwise 0.0.0.0. */
  def hostFrom(env: Map[String, String]): Host =
    env.get("INGRID_HOST").fold(defaultHost) { raw =>
      Host.fromString(raw).getOrElse(configError("INGRID_HOST", raw, "IP-Adresse oder Hostname"))
    }

  private def configError(name: String, raw: String, expected: String): Nothing =
    throw new IllegalArgumentException(s"$name='$raw' ist ungültig, erwartet: $expected")
