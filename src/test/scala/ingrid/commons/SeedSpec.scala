package ingrid.commons

import cats.effect.unsafe.implicits.global
import io.circe.Json
import io.circe.parser.parse
import io.circe.syntax.*
import org.scalatest.{EitherValues, OptionValues}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.nio.charset.StandardCharsets
import scala.util.Using

/** Checks loading of the demo data and the invariants of the domain model. */
final class SeedSpec extends AnyWordSpec with Matchers with OptionValues with EitherValues:

  import JsonCodecs.given
  import Seed.given

  private lazy val data: SeedData = Seed.load.unsafeRunSync()

  private lazy val rawJson: Json =
    val raw = Using(getClass.getResourceAsStream(Seed.resourcePath)) { s =>
      new String(s.readAllBytes(), StandardCharsets.UTF_8)
    }.get
    parse(raw).fold(e => fail(s"Demo data is not JSON: $e"), identity)

  private def course(id: String): Course = data.courses.find(_.id == id).value
  private def sessionsOf(id: String): List[Session] = data.sessions.filter(_.courseId == id)

  "Seed" should {

    "load the demo data" in {
      data.terms should have size 2
      data.timeslots should have size 6
      data.programs should have size 3
      data.rooms should have size 13
      data.lecturers should have size 8
      data.cohorts should have size 6
      data.plans should have size 3
      data.courses should have size 26
      data.sessions should have size 31
    }

    "know 15 lecture weeks for every term" in {
      data.weeks.keySet shouldBe data.terms.map(_.id).toSet
      data.weeks.values.foreach(_ should have size 15)
    }

    "have 20 of the 31 sessions scheduled" in {
      data.sessions.count(_.placed) shouldBe 20
    }

    "pass without validation errors" in {
      Seed.validate(data) shouldBe empty
    }

    "report a meaningful error if the file is missing" in {
      val err = Seed.loadFrom("/seed/gibtsnicht.json").attempt.unsafeRunSync()
      err.left.value.getMessage should include("nicht gefunden")
    }

    "report non-JSON as such" in {
      Seed.decode("x.json", "{kaputt").left.value.getMessage should include("kein gültiges JSON")
    }

    "report a mismatching schema" in {
      Seed.decode("x.json", """{"terms": []}""").left.value.getMessage should
        include("passt nicht zum Schema")
    }
  }

  "The codecs" should {

    "write the demo data back losslessly" in {
      data.asJson shouldBe rawJson
    }

    "serialize enums via their code" in {
      (CourseType.Vorlesung: CourseType).asJson shouldBe Json.fromString("VORLESUNG")
      (PlanStatus.InProgress: PlanStatus).asJson shouldBe Json.fromString("IN_BEARBEITUNG")
      (CourseKind.Block: CourseKind).asJson shouldBe Json.fromString("block")
    }

    "reject unknown enum values with name and value" in {
      val err = Json.fromString("GARTENPARTY").as[CourseType].left.value
      err.message should include("CourseType")
      err.message should include("GARTENPARTY")
    }
  }

  "The domain model" should {

    "derive the capacity from SITZPLAETZE" in {
      val room = data.rooms.find(_.id == "c-0.01").value
      room.capacity shouldBe 400
      room.equipment.exists(_.kind == EquipmentType.Sitzplaetze) shouldBe true
    }

    "compose the display name of a lecturer" in {
      data.lecturers.find(_.id == "becker").value.displayName shouldBe "Prof. Dr. Anna Becker"
      data.lecturers.find(_.id == "vogt").value.displayName shouldBe "Dr. Lena Vogt"
    }

    "normalize room names hyphen-insensitively" in {
      val room = data.rooms.find(_.id == "a-2.14").value
      room.normalizedKey shouldBe "a2.14"
      List("A-2.14", "a 2.14", "a2.14", "A_2.14").map(Room.normalize).distinct shouldBe
        List(room.normalizedKey)
    }

    "put 3 SWS on two slots but stay at nominally 3 (FR-SCH-04)" in {
      Sws.partsPerGroup(BigDecimal(3)) shouldBe 2
      Sws.scheduledSws(BigDecimal(3)) shouldBe BigDecimal(4)
      Sws.partsPerGroup(BigDecimal(2)) shouldBe 1
      Sws.partsPerGroup(BigDecimal(4)) shouldBe 2

      val se = course("e5")
      se.sws shouldBe BigDecimal(3)
      sessionsOf("e5").map(_.sws).sum shouldBe BigDecimal(3)
      sessionsOf("e5") should have size 2
    }

    "keep parallel groups as separate sessions" in {
      val ex = course("e2")
      ex.groups shouldBe 4
      ex.sessionCount shouldBe 4
      val ss = sessionsOf("e2")
      ss.map(_.group).sorted shouldBe List(1, 2, 3, 4)
      ss.count(_.placed) shouldBe 1
    }

    "link exercises to their lecture" in {
      course("e2").parentId.value shouldBe "e1"
      course("e14").parentId.value shouldBe "e11"
      course("e1").parentId shouldBe None
      data.courses.count(_.parentId.isDefined) shouldBe 5
    }

    "restrict block courses to specific weeks" in {
      val block = course("e17")
      block.kind shouldBe CourseKind.Block
      block.weeks shouldBe List(1, 2, 3)
      course("e1").weeks shouldBe empty
    }

    "set session labels only when ambiguous" in {
      val single = sessionsOf("e1").head
      single.label(groups = 1, parts = 1) shouldBe None
      sessionsOf("e2").head.label(groups = 4, parts = 1).value shouldBe "Gr. 1"
      sessionsOf("e5").last.label(groups = 1, parts = 2).value shouldBe "Teil 2"
      single.label(groups = 2, parts = 2).value shouldBe "Gr. 1 - Teil 1"
    }

    "treat an empty week list as 'all weeks'" in {
      Weeks.overlap(Nil, List(1, 2)) shouldBe true
      Weeks.overlap(List(5), Nil) shouldBe true
      Weeks.overlap(List(1, 2), List(2, 3)) shouldBe true
      Weeks.overlap(List(1, 2), List(3, 4)) shouldBe false
    }

    "not assume lecture weeks to be consecutive calendar weeks" in {
      val ws = data.weeks("ws2026")
      ws.map(_.week) shouldBe (1 to 15).toList
      // Christmas break: calendar week 51 is directly followed by calendar week 1.
      val around = ws.sliding(2).find(_.head.calendarWeek == 51).value
      around.last.calendarWeek shouldBe 1
    }
  }

  "The validation" should {

    "find unknown references" in {
      val broken = data.copy(sessions = data.sessions.map {
        case s if s.id == "e1-g1p1" => s.copy(placement = Some(Placement(0, 1, Some("x-9.99"))))
        case s                      => s
      })
      Seed.validate(broken) should contain("Session 'e1-g1p1': roomId 'x-9.99' ist unbekannt")
    }

    "find a wrong number of sessions" in {
      val broken = data.copy(sessions = data.sessions.filterNot(_.id == "e2-g4p1"))
      Seed.validate(broken).exists(_.contains("Course 'e2': 3 Termine, erwartet 4")) shouldBe true
    }

    "find duplicate IDs" in {
      val broken = data.copy(rooms = data.rooms.head :: data.rooms)
      Seed.validate(broken).exists(_.startsWith("Room: doppelte IDs")) shouldBe true
    }

    "find a room without seats" in {
      val broken = data.copy(rooms = data.rooms.map {
        case r if r.id == "c-0.01" =>
          r.copy(equipment = r.equipment.filterNot(_.kind == EquipmentType.Sitzplaetze))
        case r => r
      })
      Seed.validate(broken).exists(_.contains("ohne SITZPLAETZE")) shouldBe true
    }

    "find a count on a JA_NEIN equipment item" in {
      val broken = data.copy(rooms = data.rooms.map {
        case r if r.id == "c-0.01" =>
          r.copy(equipment = RoomEquipment(EquipmentType.FunkLan, Some(3)) :: r.equipment)
        case r => r
      })
      Seed.validate(broken).exists(_.contains("ist JA_NEIN")) shouldBe true
    }

    "find more than one responsible lecturer" in {
      val broken = data.copy(courses = data.courses.map {
        case c if c.id == "e1" => c.copy(lecturers = c.lecturers.map(_.copy(responsible = true)))
        case c                 => c
      })
      Seed.validate(broken).exists(_.contains("2 verantwortliche Lehrpersonen")) shouldBe true
    }

    "find a self-reference in parentId" in {
      val broken = data.copy(courses = data.courses.map {
        case c if c.id == "e1" => c.copy(parentId = Some("e1"))
        case c                 => c
      })
      Seed.validate(broken) should contain("Course 'e1': parentId zeigt auf sich selbst")
    }
  }
