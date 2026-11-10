package ingrid.api

import org.http4s.Status
import ingrid.support.ApiSpec

final class MasterDataRoutesSpec extends ApiSpec:

  "GET /terms" should {
    "return both terms with type and label" in withApi { api =>
      val res = api.get("/terms")
      res.status shouldBe Status.Ok
      res.ids shouldBe Vector("ws2026", "ss2027")
      res.items.head.hcursor.get[String]("type").value shouldBe "WINTERSEMESTER"
      res.items.head.hcursor.get[String]("label").value shouldBe "WiSe 2026/27"
      res.items.head.hcursor.get[Int]("startYear").value shouldBe 2026
    }
  }

  "GET /terms/{termId}/weeks" should {
    "return 15 lecture weeks with calendar week and date" in withApi { api =>
      val res = api.get("/terms/ws2026/weeks")
      res.status shouldBe Status.Ok
      res.size shouldBe 15
      res.items.head.hcursor.get[Int]("calendarWeek").value shouldBe 41
      res.items.head.hcursor.get[String]("startDate").value shouldBe "2026-10-05"
    }

    "show the Christmas break as a jump in the calendar week" in withApi { api =>
      val weeks = api.get("/terms/ws2026/weeks").items
      val w11   = weeks(10).hcursor.get[Int]("calendarWeek").value
      val w12   = weeks(11).hcursor.get[Int]("calendarWeek").value
      w11 shouldBe 51
      w12 shouldBe 1
    }

    "return 404 for an unknown term" in withApi { api =>
      val res = api.get("/terms/gibtsnicht/weeks")
      res.status shouldBe Status.NotFound
      res.str("code") shouldBe "NOT_FOUND"
    }
  }

  "GET /timeslots" should {
    "return the time grid with six slots" in withApi { api =>
      val res = api.get("/timeslots")
      res.size shouldBe 6
      res.items.head.hcursor.get[String]("start").value shouldBe "08:00"
      res.items.last.hcursor.get[String]("end").value shouldBe "19:00"
    }
  }

  "GET /stats" should {
    "return the numbers of the start page" in withApi { api =>
      val res = api.get("/stats?termId=ws2026")
      res.status shouldBe Status.Ok
      res.int("rooms") shouldBe 13
      res.int("lecturers") shouldBe 8
      res.int("cohorts") shouldBe 6
      res.int("plansInProgress") shouldBe 3
    }

    "count all cohorts without termId" in withApi { api =>
      api.get("/stats").int("cohorts") shouldBe 6
    }

    "reject an unknown term with 404" in withApi { api =>
      api.get("/stats?termId=xx").status shouldBe Status.NotFound
    }
  }

  "Unknown paths" should {
    "respond with a JSON error" in withApi { api =>
      val res = api.get("/irgendwas")
      res.status shouldBe Status.NotFound
      res.str("code") shouldBe "NOT_FOUND"
    }
  }
