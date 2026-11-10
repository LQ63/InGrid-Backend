package ingrid.bdd

import cats.effect.unsafe.implicits.global
import io.circe.{Decoder, Encoder, Json}
import io.circe.syntax.*
import io.cucumber.scala.{EN, ScalaDsl}
import org.scalatest.matchers.should.Matchers
import ingrid.commons.*
import ingrid.commons.JsonCodecs.given

/** Steps on the domain model itself: invariants of the demo data, the SWS rule, the wire codes of
  * the enums and small derived values.
  */
final class DomainSteps(world: World) extends ScalaDsl with EN with Matchers:

  private var seedData: SeedData = Seed.load.unsafeRunSync()

  // ------------------------------------------------------------------ Courses and lecturers

  Then("""the responsible lecturer of course {string} is {string}""") {
    (courseId: String, lecturerId: String) =>
      world.snapshot.requireCourse(courseId).responsibleLecturerId shouldBe Some(lecturerId)
  }

  Then("""course {string} has no responsible lecturer""") { (courseId: String) =>
    world.snapshot.requireCourse(courseId).responsibleLecturerId shouldBe None
  }

  Given("""nobody is marked as responsible for course {string}""") { (courseId: String) =>
    world.modify(s =>
      s.replaceCourse {
        val c = s.requireCourse(courseId)
        c.copy(lecturers = c.lecturers.map(_.copy(responsible = false)))
      }
    )
  }

  Then("""a course with {string} SWS has {int} session(s) per group and books {string} SWS""") {
    (sws: String, parts: Int, booked: String) =>
      Sws.partsPerGroup(BigDecimal(sws)) shouldBe parts
      Sws.scheduledSws(BigDecimal(sws)) shouldBe BigDecimal(booked)
  }

  Then("""session {string} is placed on day {int} in slot {int}""") {
    (sessionId: String, day: Int, slot: Int) =>
      world.snapshot.requireSession(sessionId).placement.map(_.at) shouldBe Some(DaySlot(day, slot))
  }

  Then("""lecturer {string} is unavailable on day {int} in slot {int}""") {
    (lecturerId: String, day: Int, slot: Int) =>
      world.snapshot.requireLecturer(lecturerId).unavailable.map(_.at) should contain(DaySlot(day, slot))
  }

  // ------------------------------------------------------------------ Demo data validation

  When("""the demo data is changed so that {string}""") { (defect: String) =>
    seedData = defect match
      case "the weeks of ws2026 start at 2" =>
        val shifted = (ws: List[Week]) => ws.map(w => w.copy(week = w.week + 1))
        seedData.copy(weeks = seedData.weeks.updatedWith("ws2026")(_.map(shifted)))
      case "the seats of room c-0.01 have no count" =>
        withEquipment("c-0.01", EquipmentType.Sitzplaetze, None)
      case "the workstations of room b-0.08 have no count" =>
        withEquipment("b-0.08", EquipmentType.Workstation, None)
      case other =>
        fail(s"Unknown defect: $other")
  }

  Then("""the validation reports {string}""") { (message: String) =>
    Seed.validate(seedData) should contain(message)
  }

  Then("""the checked demo data is rejected with {string}""") { (text: String) =>
    Seed.checked(seedData).swap.getOrElse(fail("The data was accepted")).getMessage should include(text)
  }

  private def withEquipment(roomId: String, kind: EquipmentType, count: Option[Int]): SeedData =
    seedData.copy(rooms = seedData.rooms.map {
      case r if r.id == roomId =>
        r.copy(equipment = r.equipment.map(e => if e.kind == kind then e.copy(count = count) else e))
      case r => r
    })

  // ------------------------------------------------------------------ Wire codes

  Then("""the {word} code {string} survives a JSON round trip""") { (enumName: String, code: String) =>
    enumName match
      case "CoursePlacementStatus"  => roundTrip[CoursePlacementStatus](code)
      case "RoomAvailabilityStatus" => roundTrip[RoomAvailabilityStatus](code)
      case "ConflictCode"           => roundTrip[ConflictCode](code)
      case other                    => fail(s"Unknown enum: $other")
  }

  Then("""the {word} code {string} is rejected""") { (enumName: String, code: String) =>
    val error = enumName match
      case "CoursePlacementStatus"  => Json.fromString(code).as[CoursePlacementStatus].swap.toOption
      case "RoomAvailabilityStatus" => Json.fromString(code).as[RoomAvailabilityStatus].swap.toOption
      case "ConflictCode"           => Json.fromString(code).as[ConflictCode].swap.toOption
      case other                    => fail(s"Unknown enum: $other")
    val message = error.getOrElse(fail(s"$code was accepted")).message
    message should include(enumName)
    message should include(code)
  }

  private def roundTrip[A: Decoder: Encoder](code: String): Unit =
    val decoded = Json.fromString(code).as[A].fold(e => fail(e.message), identity)
    decoded.asJson shouldBe Json.fromString(code)
