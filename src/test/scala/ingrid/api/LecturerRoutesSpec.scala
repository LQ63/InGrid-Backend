package ingrid.api

import org.http4s.Status
import ingrid.support.ApiSpec

final class LecturerRoutesSpec extends ApiSpec:

  "GET /lecturers" should {
    "return all lecturers with display name and course count" in withApi { api =>
      val res = api.get("/lecturers")
      res.status shouldBe Status.Ok
      res.size shouldBe 8
      val becker = res.items.find(_.hcursor.get[String]("id").value == "becker").value
      becker.hcursor.get[String]("displayName").value shouldBe "Prof. Dr. Anna Becker"
      becker.hcursor.get[String]("lastName").value shouldBe "Becker"
      becker.hcursor.get[String]("title").value shouldBe "Prof."
      becker.hcursor.get[String]("status").value shouldBe "INTERN"
      becker.hcursor.get[Int]("eventCount").value shouldBe 3
    }

    "include a co-assignment in the course count" in withApi { api =>
      val vogt = api.get("/lecturers").items.find(_.hcursor.get[String]("id").value == "vogt").value
      vogt.hcursor.get[String]("displayName").value shouldBe "Dr. Lena Vogt"
      vogt.hcursor.downField("title").focus.value.isNull shouldBe true
      vogt.hcursor.get[Int]("eventCount").value shouldBe 6
    }

    "return date-limited unavailable times with reason" in withApi { api =>
      val vogt = api.get("/lecturers").items.find(_.hcursor.get[String]("id").value == "vogt").value
      val unav = vogt.hcursor.downField("unavailable").focus.value.asArray.value
      unav should have size 1
      unav.head.hcursor.get[String]("reason").value shouldBe "Dienstreise"
      unav.head.hcursor.get[String]("startDate").value shouldBe "2026-11-16"
    }

    "search by name" in withApi { api =>
      api.get("/lecturers?q=kr%C3%BCger").ids shouldBe Vector("krueger")
      api.get("/lecturers?q=Mathematik").ids shouldBe Vector("neumann")
      api.get("/lecturers?q=zzz").size shouldBe 0
    }
  }

  "GET /lecturers/{id}/schedule" should {
    "return the weekly schedule including unavailable times" in withApi { api =>
      val res = api.get("/lecturers/wolf/schedule?termId=ws2026")
      res.status shouldBe Status.Ok
      val entries = res.opt("entries").asArray.value
      entries.map(_.hcursor.get[String]("courseId").value).sorted shouldBe Vector("e16", "e8")
      // `unavailable` is only filled here - the hatching in the calendar.
      res.opt("unavailable").asArray.value should have size 2
    }

    "mark the conflict of an unavailable time in the entry" in withApi { api =>
      val entries = api.get("/lecturers/wolf/schedule?termId=ws2026").opt("entries").asArray.value
      val e8 = entries.find(_.hcursor.get[String]("courseId").value == "e8").value
      e8.hcursor.get[Boolean]("hasConflict").value shouldBe true
    }

    "respond with 400 without termId" in withApi { api =>
      api.get("/lecturers/wolf/schedule").status shouldBe Status.BadRequest
    }

    "return 404 for an unknown lecturer" in withApi { api =>
      api.get("/lecturers/xx/schedule?termId=ws2026").status shouldBe Status.NotFound
    }
  }
