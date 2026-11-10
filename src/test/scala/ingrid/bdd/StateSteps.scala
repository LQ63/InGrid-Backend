package ingrid.bdd

import cats.effect.unsafe.implicits.global
import io.cucumber.scala.{EN, ScalaDsl}
import org.scalatest.matchers.should.Matchers
import ingrid.commons.*
import ingrid.scheduling.SessionPlan

/** Steps that prepare a state the demo data does not contain: a different clock, data imported with
  * foreign IDs, inconsistent records and a broken storage.
  */
final class StateSteps(world: World) extends ScalaDsl with EN with Matchers:

  // ------------------------------------------------------------------ Clock

  Given("""the API uses the system clock""") { () =>
    world.clock = None
  }

  Given("""today is {string}""") { (date: String) =>
    world.clock = Some(Clock.Fixed(s"${date}T12:00:00+01:00", date))
  }

  Then("""the system clock reports today's date as an ISO date""") { () =>
    Clock.System.today should fullyMatch regex """\d{4}-\d{2}-\d{2}"""
    Clock.System.now should startWith(Clock.System.today)
  }

  // ------------------------------------------------------------------ Additional data

  Given("""an additional room {string} of type {string} with {int} seats""") {
    (id: String, roomType: String, seats: Int) =>
      val kind = Codes.roomType(roomType).getOrElse(fail(s"Unknown room type $roomType"))
      val room = Room(
        id = id,
        name = id,
        building = Building.A,
        kind = kind,
        equipment = List(RoomEquipment(EquipmentType.Sitzplaetze, Some(seats))),
        managed = true,
        department = None
      )
      world.modify(s => s.copy(rooms = s.rooms :+ room))
  }

  Given("""the state also contains a course with the id {string} for cohort {string}""") {
    (id: String, cohortId: String) =>
      val course = Course(
        id = id,
        number = None,
        title = s"Imported course $id",
        abbreviation = None,
        courseType = CourseType.Vorlesung,
        sws = BigDecimal(2),
        groups = 1,
        kind = CourseKind.Weekly,
        weeks = Nil,
        expectedParticipants = None,
        maxParticipants = None,
        language = Language.German,
        lecturers = Nil,
        cohortIds = List(cohortId),
        parentId = None
      )
      world.modify(s => SessionPlan.applyTo(s.withCourses(s.courses :+ course), course))
  }

  Given("""the state also contains a plan with the id {string} for cohort {string}""") {
    (id: String, cohortId: String) =>
      val plan = Plan(id, cohortId, "ws2026", PlanStatus.InProgress, "2026-10-01T08:00:00+02:00")
      world.modify(s => s.withPlans(s.plans :+ plan))
  }

  Given("""the state contains a session {string} of the missing course {string}""") {
    (sessionId: String, courseId: String) =>
      val orphan = Session(sessionId, courseId, group = 1, part = 1, sws = BigDecimal(2), placement = None)
      world.modify(s => s.withSessions(s.sessions :+ orphan))
  }

  Given("""the storage returns a corrupted list of terms""") { () =>
    // A `null` list makes every read of the terms throw a NullPointerException - a stand-in for any
    // unexpected technical failure that is not a domain error.
    world.modify(_.copy(terms = null))
  }

  // ------------------------------------------------------------------ Direct state access

  Then("""the stored state contains {int} courses""") { (count: Int) =>
    world.store.read.unsafeRunSync().courses should have size count
  }
