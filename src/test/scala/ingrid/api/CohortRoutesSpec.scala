package ingrid.api

import org.http4s.Status
import ingrid.support.ApiSpec

final class CohortRoutesSpec extends ApiSpec:

  "GET /programs" should {
    "return the study programs" in withApi { api =>
      val res = api.get("/programs")
      res.ids shouldBe Vector("inf", "winf", "ds")
      res.items.head.hcursor.get[String]("abbreviation").value shouldBe "INF"
    }
  }

  "GET /programs/{id}/cohorts" should {
    "return the cohorts of a study program by semester level" in withApi { api =>
      val res = api.get("/programs/inf/cohorts?termId=ws2026")
      res.ids shouldBe Vector("inf1", "inf3", "inf5")
    }

    "respond with 400 without termId" in withApi { api =>
      api.get("/programs/inf/cohorts").status shouldBe Status.BadRequest
    }

    "return 404 for an unknown study program" in withApi { api =>
      api.get("/programs/xx/cohorts?termId=ws2026").status shouldBe Status.NotFound
    }
  }

  "GET /cohorts" should {
    "return all cohorts with counters" in withApi { api =>
      val res = api.get("/cohorts")
      res.size shouldBe 6
      val inf3 = res.items.find(_.hcursor.get[String]("id").value == "inf3").value
      inf3.hcursor.get[String]("label").value shouldBe "INF 3"
      inf3.hcursor.get[Int]("eventCount").value shouldBe 13
      inf3.hcursor.get[Int]("placedCount").value shouldBe 5
      inf3.hcursor.get[String]("planId").value shouldBe "p1"
      inf3.hcursor.downField("program").get[String]("abbreviation").value shouldBe "INF"
    }

    "return planId as null without a plan" in withApi { api =>
      val inf1 = api.get("/cohorts").items.find(_.hcursor.get[String]("id").value == "inf1").value
      inf1.hcursor.downField("planId").focus.value.isNull shouldBe true
    }

    "filter by study program and semester level" in withApi { api =>
      api.get("/cohorts?programId=inf").ids shouldBe Vector("inf1", "inf3", "inf5")
      api.get("/cohorts?programId=inf&semester=3").ids shouldBe Vector("inf3")
    }

    "search by label" in withApi { api =>
      api.get("/cohorts?q=DS").ids shouldBe Vector("ds1")
    }
  }

  "POST /cohorts" should {
    "create a new cohort with an ID made of study program and semester level" in withApi { api =>
      val res = api.post("/cohorts", jsonOf("programId" -> "inf".j, "semester" -> 7.j, "termId" -> "ws2026".j, "students" -> 30.j))
      res.status shouldBe Status.Created
      res.str("id") shouldBe "inf7"
      res.str("label") shouldBe "INF 7"
      res.int("eventCount") shouldBe 0
      api.get("/cohorts").size shouldBe 7
    }

    "reject a duplicate cohort with 409" in withApi { api =>
      val res = api.post("/cohorts", jsonOf("programId" -> "inf".j, "semester" -> 3.j, "termId" -> "ws2026".j))
      res.status shouldBe Status.Conflict
      res.str("code") shouldBe "CONFLICT"
    }

    "reject an unknown study program with 404" in withApi { api =>
      api.post("/cohorts", jsonOf("programId" -> "xx".j, "semester" -> 1.j, "termId" -> "ws2026".j)).status shouldBe
        Status.NotFound
    }

    "reject an invalid semester level with 400" in withApi { api =>
      api.post("/cohorts", jsonOf("programId" -> "inf".j, "semester" -> 0.j, "termId" -> "ws2026".j)).status shouldBe
        Status.BadRequest
    }

    "reject a missing required value with 400" in withApi { api =>
      api.post("/cohorts", jsonOf("programId" -> "inf".j)).status shouldBe Status.BadRequest
    }
  }

  "GET /cohorts/{id}" should {
    "return the header of the cohort detail" in withApi { api =>
      api.get("/cohorts/inf3").str("label") shouldBe "INF 3"
    }

    "return 404 for an unknown cohort" in withApi { api =>
      api.get("/cohorts/xx").status shouldBe Status.NotFound
    }
  }

  "GET /cohorts/{id}/courses" should {
    "return all courses of the cohort" in withApi { api =>
      val res = api.get("/cohorts/inf3/courses?termId=ws2026")
      res.status shouldBe Status.Ok
      res.size shouldBe 9
    }

    "sort a lecture before its exercises" in withApi { api =>
      val ids = api.get("/cohorts/inf3/courses?termId=ws2026").ids
      ids.indexOf("e1") should be < ids.indexOf("e2")
      ids.indexOf("e3") should be < ids.indexOf("e4")
    }

    "nest exercises below the lecture with tree=true" in withApi { api =>
      val res = api.get("/cohorts/inf3/courses?termId=ws2026&tree=true")
      res.size shouldBe 5
      val e1 = res.items.find(_.hcursor.get[String]("id").value == "e1").value
      val children = e1.hcursor.downField("children").focus.value.asArray.value
      children.map(_.hcursor.get[String]("id").value) shouldBe Vector("e2")
    }

    "filter by course type" in withApi { api =>
      api.get("/cohorts/inf3/courses?termId=ws2026&type=UEBUNG").ids.sorted shouldBe
        Vector("e2", "e4", "e9")
    }

    "filter by lecturer, including co-assignments" in withApi { api =>
      api.get("/cohorts/inf3/courses?termId=ws2026&lecturerId=vogt").ids.sorted shouldBe
        Vector("e1", "e2", "e4", "e9")
    }

    "filter by status" in withApi { api =>
      api.get("/cohorts/inf3/courses?termId=ws2026&status=conflict").ids shouldBe Vector("e8")
      api.get("/cohorts/inf3/courses?termId=ws2026&status=open").ids.sorted shouldBe
        Vector("e2", "e4", "e5", "e7", "e9")
    }

    "filter by day" in withApi { api =>
      api.get("/cohorts/inf3/courses?termId=ws2026&day=0").ids shouldBe Vector("e1")
    }

    "search by title" in withApi { api =>
      api.get("/cohorts/inf3/courses?termId=ws2026&q=datenbank").ids.sorted shouldBe
        Vector("e3", "e4")
    }

    "stay empty for a different term" in withApi { api =>
      api.get("/cohorts/inf3/courses?termId=ss2027").size shouldBe 0
    }

    "respond with 400 without termId" in withApi { api =>
      api.get("/cohorts/inf3/courses").status shouldBe Status.BadRequest
    }
  }

  "GET /cohorts/{id}/schedule" should {
    "return the weekly schedule of the cohort" in withApi { api =>
      val res = api.get("/cohorts/inf3/schedule?termId=ws2026")
      val entries = res.opt("entries").asArray.value
      entries should have size 5
      entries.head.hcursor.downField("cohorts").focus.value.asArray.value.head
        .hcursor.get[String]("label").value shouldBe "INF 3"
    }

    "include the group label for parallel groups" in withApi { api =>
      val entries = api.get("/cohorts/inf3/schedule?termId=ws2026").opt("entries").asArray.value
      val e2 = entries.find(_.hcursor.get[String]("courseId").value == "e2").value
      e2.hcursor.get[String]("groupLabel").value shouldBe "Gr. 1"
    }
  }
