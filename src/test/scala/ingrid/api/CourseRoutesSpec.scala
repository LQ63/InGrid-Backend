package ingrid.api

import io.circe.Json
import org.http4s.Status
import ingrid.support.ApiSpec

final class CourseRoutesSpec extends ApiSpec:

  "GET /courses/{id}" should {
    "return the detail panel with sessions and children" in withApi { api =>
      val res = api.get("/courses/e1")
      res.status shouldBe Status.Ok
      res.str("title") shouldBe "Algorithmen und Datenstrukturen"
      res.str("type") shouldBe "VORLESUNG"
      res.int("sessionCount") shouldBe 1
      res.int("placedCount") shouldBe 1
      res.opt("sessions").asArray.value should have size 1
      res.opt("children").asArray.value.map(_.hcursor.get[String]("id").value) shouldBe Vector("e2")
      res.opt("lecturers").asArray.value should have size 2
    }

    "name the responsible lecturer first" in withApi { api =>
      val lecs = api.get("/courses/e1").opt("lecturers").asArray.value
      lecs.head.hcursor.get[Boolean]("responsible").value shouldBe true
      lecs.head.hcursor.downField("lecturer").get[String]("id").value shouldBe "becker"
    }

    "resolve the parent reference for an exercise" in withApi { api =>
      val res = api.get("/courses/e2")
      res.str("parentId") shouldBe "e1"
      res.opt("parent").hcursor.get[String]("title").value shouldBe "Algorithmen und Datenstrukturen"
      res.int("sessionCount") shouldBe 4
    }

    "return 404 for an unknown course" in withApi { api =>
      api.get("/courses/xx").status shouldBe Status.NotFound
    }
  }

  "POST /courses" should {
    "create a course including its sessions" in withApi { api =>
      val body = jsonOf(
        "title" -> "Verteilte Systeme".j,
        "type" -> "VORLESUNG".j,
        "cohortId" -> "inf5".j,
        "lecturerId" -> "wolf".j,
        "expectedParticipants" -> 110.j
      )
      val res = api.post("/courses", body)
      res.status shouldBe Status.Created
      res.str("id") shouldBe "e27"
      res.int("sessionCount") shouldBe 1
      res.int("placedCount") shouldBe 0
      res.opt("sessions").asArray.value.head.hcursor.downField("placement").focus.value.isNull shouldBe true
    }

    "compute the sessions from groups and sws" in withApi { api =>
      val body = jsonOf(
        "title" -> "Labor".j, "type" -> "PRAKTIKUM".j, "cohortId" -> "inf5".j,
        "sws" -> 3.j, "groups" -> 2.j
      )
      val res = api.post("/courses", body)
      // 2 groups x ceil(3/2) parts = 4 sessions, nominally it stays at 3 SWS.
      res.int("sessionCount") shouldBe 4
      val sws = res.opt("sessions").asArray.value.map(_.hcursor.get[BigDecimal]("sws").value)
      sws.take(2) shouldBe Vector(BigDecimal(2), BigDecimal(1))
    }

    "create a block course with weeks" in withApi { api =>
      val body = jsonOf(
        "title" -> "Blockkurs".j, "type" -> "BLOCKVERANSTALTUNG".j, "cohortId" -> "inf5".j,
        "kind" -> "block".j, "weeks" -> Json.arr(1.j, 2.j)
      )
      val res = api.post("/courses", body)
      res.status shouldBe Status.Created
      res.str("kind") shouldBe "block"
      res.opt("weeks").asArray.value.map(_.asNumber.value.toInt.value) shouldBe Vector(1, 2)
    }

    "reject an unknown cohort with 404" in withApi { api =>
      api.post("/courses", jsonOf("title" -> "X".j, "type" -> "VORLESUNG".j, "cohortId" -> "xx".j)).status shouldBe
        Status.NotFound
    }

    "reject sws of 0 with 400" in withApi { api =>
      val body = jsonOf("title" -> "X".j, "type" -> "VORLESUNG".j, "cohortId" -> "inf5".j, "sws" -> 0.j)
      api.post("/courses", body).status shouldBe Status.BadRequest
    }

    "reject a week outside the term with 400" in withApi { api =>
      val body = jsonOf(
        "title" -> "X".j, "type" -> "VORLESUNG".j, "cohortId" -> "inf5".j,
        "weeks" -> Json.arr(99.j)
      )
      val res = api.post("/courses", body)
      res.status shouldBe Status.BadRequest
      res.str("message") should include("99")
    }

    "reject an unknown course type with 400" in withApi { api =>
      api.post("/courses", jsonOf("title" -> "X".j, "type" -> "TANZKURS".j, "cohortId" -> "inf5".j)).status shouldBe
        Status.BadRequest
    }
  }

  "PATCH /courses/{id}" should {
    "add sessions for more SWS and keep the placement" in withApi { api =>
      val res = api.patch("/courses/e1", jsonOf("sws" -> 4.j))
      res.status shouldBe Status.Ok
      res.int("sessionCount") shouldBe 2
      val sessions = res.opt("sessions").asArray.value
      // The first part keeps day, slot and room; the second one is open.
      sessions.head.hcursor.downField("placement").get[Int]("day").value shouldBe 0
      sessions.head.hcursor.downField("placement").downField("room").get[String]("id").value shouldBe "a-1.02"
      sessions.last.hcursor.downField("placement").focus.value.isNull shouldBe true
    }

    "remove sessions for fewer groups" in withApi { api =>
      val res = api.patch("/courses/e2", jsonOf("groups" -> 2.j))
      res.int("sessionCount") shouldBe 2
      api.get("/courses/e2/sessions").ids shouldBe Vector("e2-g1p1", "e2-g2p1")
    }

    "move the link via parentId" in withApi { api =>
      api.patch("/courses/e2", jsonOf("parentId" -> "e3".j)).str("parentId") shouldBe "e3"
      api.get("/courses/e3/children").ids should contain("e2")
    }

    "remove the link with parentId null" in withApi { api =>
      val res = api.patch("/courses/e2", Json.obj("parentId" -> Json.Null))
      res.status shouldBe Status.Ok
      res.opt("parentId").isNull shouldBe true
      api.get("/courses/e1/children").size shouldBe 0
    }

    "change the weeks of a block course" in withApi { api =>
      val res = api.patch("/courses/e17", jsonOf("weeks" -> Json.arr(5.j, 6.j)))
      res.opt("weeks").asArray.value.map(_.asNumber.value.toInt.value) shouldBe Vector(5, 6)
    }

    "require at least one field" in withApi { api =>
      api.patch("/courses/e1", Json.obj()).status shouldBe Status.BadRequest
    }

    "reject a self-reference with 400" in withApi { api =>
      api.patch("/courses/e1", jsonOf("parentId" -> "e1".j)).status shouldBe Status.BadRequest
    }

    "reject an invalid week with 400" in withApi { api =>
      api.patch("/courses/e1", jsonOf("weeks" -> Json.arr(99.j))).status shouldBe Status.BadRequest
    }

    "return 404 for an unknown course" in withApi { api =>
      api.patch("/courses/xx", jsonOf("sws" -> 2.j)).status shouldBe Status.NotFound
    }
  }

  "DELETE /courses/{id}" should {
    "reject a course with children without cascade with 409" in withApi { api =>
      val res = api.delete("/courses/e1")
      res.status shouldBe Status.Conflict
      res.str("message") should include("cascade")
    }

    "delete the children as well with cascade=true" in withApi { api =>
      api.delete("/courses/e1?cascade=true").status shouldBe Status.NoContent
      api.get("/courses/e1").status shouldBe Status.NotFound
      api.get("/courses/e2").status shouldBe Status.NotFound
    }

    "delete a course without children directly" in withApi { api =>
      api.delete("/courses/e5").status shouldBe Status.NoContent
      api.get("/courses/e5/sessions").status shouldBe Status.NotFound
    }

    "return 404 for an unknown course" in withApi { api =>
      api.delete("/courses/xx").status shouldBe Status.NotFound
    }
  }

  "GET /courses/{id}/children" should {
    "return the linked exercises" in withApi { api =>
      api.get("/courses/e1/children").ids shouldBe Vector("e2")
      api.get("/courses/e5/children").size shouldBe 0
    }
  }

  "POST /courses/{id}/children" should {
    "create an exercise with inherited data" in withApi { api =>
      val res = api.post("/courses/e5/children", jsonOf("type" -> "UEBUNG".j, "groups" -> 3.j))
      res.status shouldBe Status.Created
      res.str("title") shouldBe "Software Engineering"
      res.str("type") shouldBe "UEBUNG"
      res.str("parentId") shouldBe "e5"
      res.int("sessionCount") shouldBe 3
      api.get("/courses/e5/children").size shouldBe 1
    }

    "take over its own lecturer" in withApi { api =>
      val res = api.post("/courses/e5/children", jsonOf("type" -> "UEBUNG".j, "lecturerId" -> "vogt".j))
      res.opt("lecturers").asArray.value.head.hcursor.downField("lecturer").get[String]("id").value shouldBe "vogt"
    }

    "return 404 for an unknown lecture" in withApi { api =>
      api.post("/courses/xx/children", jsonOf("type" -> "UEBUNG".j)).status shouldBe Status.NotFound
    }
  }

  "GET /courses/{id}/sessions" should {
    "return all sessions with group, part and label" in withApi { api =>
      val res = api.get("/courses/e2/sessions")
      res.size shouldBe 4
      res.ids shouldBe Vector("e2-g1p1", "e2-g2p1", "e2-g3p1", "e2-g4p1")
      res.items.head.hcursor.get[String]("label").value shouldBe "Gr. 1"
      res.items.head.hcursor.downField("placement").downField("room").get[String]("name").value shouldBe "A 2.14"
    }

    "set no label when there is only one session" in withApi { api =>
      val res = api.get("/courses/e1/sessions")
      res.items.head.hcursor.downField("label").focus.value.isNull shouldBe true
    }
  }
