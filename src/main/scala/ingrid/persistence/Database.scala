package ingrid.persistence

import cats.effect.{IO, Resource}
import doobie.Transactor
import doobie.hikari.HikariTransactor
import doobie.util.ExecutionContexts
import ingrid.commons.SnapshotRepository
import org.flywaydb.core.Flyway

final case class DbConfig(url: String, user: String, password: String, reset: Boolean)

/** Database configuration, migration and connection pool.
  *
  * Without `INGRID_DB_URL` the backend keeps running purely in memory - that is what `mvn
  * exec:java` and the frontend's mock-server setup rely on. A value that is set but invalid is an
  * error, just like `INGRID_PORT`: falling back silently would hide the misconfiguration.
  */
object Database:

  val urlVar: String      = "INGRID_DB_URL"
  val userVar: String     = "INGRID_DB_USER"
  val passwordVar: String = "INGRID_DB_PASSWORD"
  val resetVar: String    = "INGRID_DB_RESET"

  private val driver        = "org.postgresql.Driver"
  private val migrationPath = "classpath:db/migration"

  /** `None` means: no database configured. */
  def configFrom(env: Map[String, String]): Option[DbConfig] =
    env.get(urlVar).map { url =>
      if !url.startsWith("jdbc:postgresql:") then
        throw new IllegalArgumentException(
          s"$urlVar='$url' ist ungültig, erwartet: jdbc:postgresql://host:port/datenbank"
        )
      DbConfig(
        url = url,
        user = env.getOrElse(userVar, "ingrid"),
        password = env.getOrElse(passwordVar, ""),
        reset = flag(env, resetVar)
      )
    }

  private def flag(env: Map[String, String], name: String): Boolean =
    env.get(name).map(_.toLowerCase) match
      case None | Some("false") | Some("")  => false
      case Some("true")                     => true
      case Some(other) =>
        throw new IllegalArgumentException(s"$name='$other' ist ungültig, erwartet: true oder false")

  /** Runs the migrations and returns how many were applied.
    *
    * With `INGRID_DB_RESET=true` the schema is dropped first - that is how the demo data is
    * restored for a presentation, since the state now survives a restart.
    */
  def migrate(config: DbConfig): IO[Int] = IO.blocking {
    val flyway = Flyway
      .configure()
      .dataSource(config.url, config.user, config.password)
      .locations(migrationPath)
      .cleanDisabled(!config.reset)
      .load()
    if config.reset then flyway.clean()
    flyway.migrate().migrationsExecuted
  }

  def transactor(config: DbConfig): Resource[IO, Transactor[IO]] =
    for
      connectEC <- ExecutionContexts.fixedThreadPool[IO](8)
      xa <- HikariTransactor.newHikariTransactor[IO](
        driver,
        config.url,
        config.user,
        config.password,
        connectEC
      )
    yield xa

  /** Migrated schema plus a pooled repository, released with the server. */
  def repository(config: DbConfig): Resource[IO, SnapshotRepository] =
    Resource.eval(migrate(config)).flatMap(_ => transactor(config)).map(new PostgresRepository(_))
