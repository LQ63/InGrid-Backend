package ingrid.api

import io.circe.Json
import org.http4s.Status
import ingrid.support.ApiSpec

final class SchedulingRoutesSpec extends ApiSpec:

  private def at(day: Int, slot: Int): Json = jsonOf("day" -> day.j, "slot" -> slot.j)

  "PUT /sessions/{id}/placement" should {
    "choose the smallest suitable free room without roomId" in withApi { api =>
      val res = api.put("/sessions/e5-g1p1/placement", at(0, 0))
      res.status shouldBe Status.Ok
      // Software Engineering needs 140 seats; A 1.02 with 150 is the smallest free one.
      res.opt("placement").hcursor.downField("room").get[String]("id").value shouldBe "a-1.02"
      res.codes shouldBe empty
    }

    "take over an explicitly chosen room" in withApi { api =>
      val res = api.put("/sessions/e5-g1p1/placement", jsonOf("day" -> 0.j, "slot" -> 0.j, "roomId" -> "a-2.16".j))
      res.opt("placement").hcursor.downField("room").get[String]("id").value shouldBe "a-2.16"
      // A room that is too small is not prevented but reported.
      res.codes should contain("ROOM_TOO_SMALL")
    }

    "report an unsuitable room but allow it" in withApi { api =>
      val res = api.put("/sessions/e5-g1p1/placement", jsonOf("day" -> 0.j, "slot" -> 0.j, "roomId" -> "b-1.20".j))
      res.status shouldBe Status.Ok
      res.codes should contain("ROOM_UNSUITABLE")
    }

    "report NO_ROOM if no room is large enough" in withApi { api =>
      // The largest room has 400 seats.
      val created = api.post(
        "/courses",
        jsonOf(
          "title" -> "Massenvorlesung".j,
          "type" -> "VORLESUNG".j,
          "cohortId" -> "inf1".j,
          "expectedParticipants" -> 500.j
        )
      )
      val sessionId = created.opt("sessions").asArray.value.head.hcursor.get[String]("id").value
      val res       = api.put(s"/sessions/$sessionId/placement", at(1, 4))
      res.status shouldBe Status.Ok
      res.opt("placement").hcursor.downField("room").focus.value.isNull shouldBe true
      res.codes should contain("NO_ROOM")
    }

    "choose the smallest sufficient room, not the largest" in withApi { api =>
      // Mathematik I needs 180 seats: A 1.01 with 250 comes before C 0.01 with 400.
      val res = api.put("/sessions/e11-g1p1/placement", at(0, 0))
      res.opt("placement").hcursor.downField("room").get[String]("id").value shouldBe "a-1.01"
    }

    "move a session" in withApi { api =>
      api.put("/sessions/e1-g1p1/placement", at(2, 4))
      val sessions = api.get("/courses/e1/sessions")
      sessions.items.head.hcursor.downField("placement").get[Int]("day").value shouldBe 2
      sessions.items.head.hcursor.downField("placement").get[Int]("slot").value shouldBe 4
    }

    "reject an invalid day with 400" in withApi { api =>
      api.put("/sessions/e5-g1p1/placement", at(9, 0)).status shouldBe Status.BadRequest
    }

    "reject an unknown session with 404" in withApi { api =>
      api.put("/sessions/xx/placement", at(0, 0)).status shouldBe Status.NotFound
    }

    "reject an unknown room with 404" in withApi { api =>
      api.put("/sessions/e5-g1p1/placement", jsonOf("day" -> 0.j, "slot" -> 0.j, "roomId" -> "xx".j)).status shouldBe
        Status.NotFound
    }
  }

  "The conflict rules" should {
    "not report COHORT_OVERLAP for parallel groups of the same course" in withApi { api =>
      // Group 1 is on d2/s3; put group 2 on the same slot.
      val res = api.put("/sessions/e2-g2p1/placement", at(2, 3))
      res.codes should not contain "COHORT_OVERLAP"
      // But the same lecturer teaches both groups at the same time - that is a conflict.
      res.codes should contain("LECTURER_DOUBLE_BOOKED")
    }

    "report an overlap in the same cohort" in withApi { api =>
      // Put Compilerbau (inf5) on the slot of the project seminar (inf5).
      val res = api.put("/sessions/e18-g1p1/placement", at(4, 1))
      res.codes should contain("COHORT_OVERLAP")
    }

    "report no conflict if the weeks do not overlap" in withApi { api =>
      // The project seminar is in weeks 1 to 3; restrict Compilerbau to week 8.
      api.patch("/courses/e18", jsonOf("weeks" -> Json.arr(8.j))).status shouldBe Status.Ok
      val res = api.put("/sessions/e18-g1p1/placement", at(4, 1))
      res.status shouldBe Status.Ok
      res.codes should not contain "COHORT_OVERLAP"
    }

    "report a room double booking" in withApi { api =>
      val res = api.put("/sessions/e18-g1p1/placement", jsonOf("day" -> 4.j, "slot" -> 1.j, "roomId" -> "a-2.16".j))
      res.codes should contain("ROOM_DOUBLE_BOOKED")
    }

    "report an unavailable time of the lecturer" in withApi { api =>
      // Wolf is unavailable on Thursday in the third slot.
      val res = api.put("/sessions/e16-g1p1/placement", at(3, 2))
      res.codes should contain("LECTURER_UNAVAILABLE")
    }
  }

  "DELETE /sessions/{id}/placement" should {
    "unschedule a session" in withApi { api =>
      api.delete("/sessions/e1-g1p1/placement").status shouldBe Status.NoContent
      api.get("/courses/e1").int("placedCount") shouldBe 0
      api.get("/courses/e1/sessions").items.head.hcursor.downField("placement").focus.value.isNull shouldBe true
    }

    "return 404 for an unknown session" in withApi { api =>
      api.delete("/sessions/xx/placement").status shouldBe Status.NotFound
    }
  }

  "POST /placement-check" should {
    "return a result for all 30 day-slot combinations" in withApi { api =>
      val res = api.post("/placement-check", jsonOf("sessionId" -> "e5-g1p1".j, "termId" -> "ws2026".j))
      res.status shouldBe Status.Ok
      res.size shouldBe 30
      res.items.map(_.hcursor.get[Int]("day").value).distinct.sorted shouldBe Vector(0, 1, 2, 3, 4)
      res.items.map(_.hcursor.get[Int]("slot").value).distinct.sorted shouldBe Vector(0, 1, 2, 3, 4, 5)
    }

    "name a room suggestion and the conflicts per slot" in withApi { api =>
      val res = api.post("/placement-check", jsonOf("sessionId" -> "e5-g1p1".j, "termId" -> "ws2026".j))
      val montagFrueh = res.items.find(e =>
        e.hcursor.get[Int]("day").value == 0 && e.hcursor.get[Int]("slot").value == 0
      ).value
      montagFrueh.hcursor.get[String]("suggestedRoomId").value shouldBe "a-1.02"
      montagFrueh.hcursor.downField("conflicts").focus.value.asArray.value shouldBe empty
    }

    "reject an unknown session with 404" in withApi { api =>
      api.post("/placement-check", jsonOf("sessionId" -> "xx".j, "termId" -> "ws2026".j)).status shouldBe
        Status.NotFound
    }

    "reject an unknown term with 404" in withApi { api =>
      api.post("/placement-check", jsonOf("sessionId" -> "e5-g1p1".j, "termId" -> "xx".j)).status shouldBe
        Status.NotFound
    }
  }
