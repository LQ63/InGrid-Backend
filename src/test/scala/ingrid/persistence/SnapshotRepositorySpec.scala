package ingrid.persistence

import cats.effect.IO
import cats.effect.unsafe.implicits.global
import doobie.implicits.*
import org.scalatest.{EitherValues, OptionValues}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import ingrid.Main
import ingrid.commons.*

/** Contract of the persistence port (ADR-0008).
  *
  * The PostgreSQL part only runs with `INGRID_DB_URL` set - locally via `docker compose up -d db`,
  * in CI via the `postgres` service. Without it those tests are reported as canceled, not passed,
  * so a missing database can never look like a green run.
  *
  * The central test is the round trip: the snapshot that goes in has to come back out `==`. That
  * one assertion covers the whole column mapping, including list order, because `Snapshot` is a
  * case class and compares its lists element by element.
  */
final class SnapshotRepositorySpec extends AnyWordSpec with Matchers with OptionValues with EitherValues:

  private val seed: Snapshot = Snapshot.from(Seed.load.unsafeRunSync())

  /** `reset` drops and recreates the schema, so every test starts on an empty database. */
  private val config: Option[DbConfig] =
    Database.configFrom(sys.env + (Database.resetVar -> "true"))

  private def withRepo[A](f: SnapshotRepository => IO[A]): A =
    val c = config.getOrElse(
      cancel(s"${Database.urlVar} nicht gesetzt - PostgreSQL-Tests übersprungen")
    )
    Database.repository(c).use(f).unsafeRunSync()

  "The configuration" should {

    "treat a missing INGRID_DB_URL as 'no database'" in {
      Database.configFrom(Map.empty) shouldBe None
    }

    "read user, password and reset flag" in {
      val c = Database
        .configFrom(
          Map(
            Database.urlVar      -> "jdbc:postgresql://localhost:5432/ingrid",
            Database.userVar     -> "planner",
            Database.passwordVar -> "secret",
            Database.resetVar    -> "true"
          )
        )
        .value
      c.user shouldBe "planner"
      c.password shouldBe "secret"
      c.reset shouldBe true
    }

    "default user and reset flag" in {
      val c = Database.configFrom(Map(Database.urlVar -> "jdbc:postgresql://db/ingrid")).value
      c.user shouldBe "ingrid"
      c.password shouldBe ""
      c.reset shouldBe false
    }

    "reject a URL for another database" in {
      val thrown = intercept[IllegalArgumentException] {
        Database.configFrom(Map(Database.urlVar -> "jdbc:mysql://localhost/ingrid"))
      }
      thrown.getMessage should include("jdbc:postgresql")
    }

    "reject a reset flag that is neither true nor false" in {
      val thrown = intercept[IllegalArgumentException] {
        Database.configFrom(
          Map(Database.urlVar -> "jdbc:postgresql://db/ingrid", Database.resetVar -> "vielleicht")
        )
      }
      thrown.getMessage should include(Database.resetVar)
    }
  }

  "The in-memory repository" should {

    "report an empty state so that the caller imports the demo data" in {
      SnapshotRepository.inMemory.load(Scope.All).unsafeRunSync() shouldBe None
    }

    "accept a save without storing anything" in {
      val repo = SnapshotRepository.inMemory
      repo.save(Snapshot.empty, seed).unsafeRunSync()
      repo.load(Scope.All).unsafeRunSync() shouldBe None
    }
  }

  "The PostgreSQL repository" should {

    "report an empty database as None" in withRepo { repo =>
      repo.load(Scope.All).map(_ shouldBe None)
    }

    "round-trip the demo data unchanged" in withRepo { repo =>
      for
        _      <- repo.save(Snapshot.empty, seed)
        loaded <- repo.load(Scope.All)
      yield loaded.value shouldBe seed
    }

    "round-trip a placement" in withRepo { repo =>
      val session = seed.sessions.find(_.placement.isEmpty).value
      val moved   = session.copy(placement = Some(Placement(2, 3, Some(seed.rooms.head.id))))
      val next    = seed.replaceSession(moved)
      for
        _      <- repo.save(Snapshot.empty, seed)
        _      <- repo.save(seed, next)
        loaded <- repo.load(Scope.All)
      yield
        loaded.value shouldBe next
        loaded.value.requireSession(session.id).placement.value.at shouldBe DaySlot(2, 3)
    }

    "round-trip an unscheduled session" in withRepo { repo =>
      val session = seed.sessions.find(_.placed).value
      val next    = seed.replaceSession(session.copy(placement = None))
      for
        _      <- repo.save(Snapshot.empty, seed)
        _      <- repo.save(seed, next)
        loaded <- repo.load(Scope.All)
      yield loaded.value.requireSession(session.id).placed shouldBe false
    }

    "round-trip a deletion, including the dependent sessions" in withRepo { repo =>
      val course = seed.courses.find(c => seed.childrenOf(c.id).isEmpty).value
      val next = seed
        .withCourses(seed.courses.filterNot(_.id == course.id))
        .withSessions(seed.sessions.filterNot(_.courseId == course.id))
      for
        _      <- repo.save(Snapshot.empty, seed)
        _      <- repo.save(seed, next)
        loaded <- repo.load(Scope.All)
      yield
        loaded.value shouldBe next
        loaded.value.courseById.get(course.id) shouldBe None
        loaded.value.sessions.filter(_.courseId == course.id) shouldBe Nil
    }

    "round-trip an added course with its sessions" in withRepo { repo =>
      val parent = seed.courses.find(_.lecturers.nonEmpty).value
      val child  = parent.copy(id = "e999", parentId = Some(parent.id), groups = 2)
      val next   = seed.withCourses(seed.courses :+ child)
      for
        _      <- repo.save(Snapshot.empty, seed)
        _      <- repo.save(seed, next)
        loaded <- repo.load(Scope.All)
      yield
        loaded.value shouldBe next
        loaded.value.childrenOf(parent.id).map(_.id) should contain("e999")
    }

    "fail loudly on a stored code that no enum case knows" in withRepo { repo =>
      val transactor = Database.transactor(config.value)
      val corrupt    = sql"update terms set kind = 'UNSINN'".update.run
      for
        _      <- repo.save(Snapshot.empty, seed)
        _      <- transactor.use(corrupt.transact(_))
        thrown <- repo.load(Scope.All).attempt
      yield thrown.left.value.getMessage.should(include("TermType"))
    }
  }

  "The entry point" should {

    // Both starts in one test on purpose: the second one must find what the first one wrote, and
    // it is the only path that migrates without dropping the schema first.
    "take its store from the database and import the demo data only once" in {
      val env = sys.env
      if config.isEmpty then cancel(s"${Database.urlVar} nicht gesetzt - PostgreSQL-Tests übersprungen")

      val fresh    = Main.storeFrom(env + (Database.resetVar -> "true")).use(_.read).unsafeRunSync()
      val restart  = Main.storeFrom(env - Database.resetVar).use(_.read).unsafeRunSync()

      fresh shouldBe seed
      restart shouldBe seed
    }
  }

  "The store on PostgreSQL" should {

    "import the demo data once and find it again afterwards" in withRepo { repo =>
      for
        (first, imported)  <- Store.persisted(repo)
        firstState         <- first.read
        (second, reloaded) <- Store.persisted(repo)
        secondState        <- second.read
      yield
        imported shouldBe true
        reloaded shouldBe false
        firstState shouldBe seed
        secondState shouldBe seed
    }

    "persist a mutation so that a new store sees it" in withRepo { repo =>
      val session = seed.sessions.find(_.placement.isEmpty).value
      for
        (store, _) <- Store.persisted(repo)
        _ <- store.mutate { s =>
          val moved = s.requireSession(session.id).copy(placement = Some(Placement(1, 1, None)))
          (s.replaceSession(moved), ())
        }
        (fresh, _) <- Store.persisted(repo)
        state      <- fresh.read
      yield state.requireSession(session.id).placement.value.at shouldBe DaySlot(1, 1)
    }

    "write nothing when the mutation fails" in withRepo { repo =>
      for
        (store, _) <- Store.persisted(repo)
        failed <- store
          .mutate[Unit](_ => throw ApiError.badRequest("abgelehnt"))
          .attempt
        state      <- store.read
        (fresh, _) <- Store.persisted(repo)
        persisted  <- fresh.read
      yield
        failed.left.value.shouldBe(a[ApiError])
        state shouldBe seed
        persisted shouldBe seed
    }
  }
