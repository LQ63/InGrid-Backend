package ingrid.api

import org.http4s.Status
import ingrid.support.ApiSpec

final class RoomRoutesSpec extends ApiSpec:

  "GET /rooms" should {
    "return all rooms with derived capacity and occupancy" in withApi { api =>
      val res = api.get("/rooms")
      res.status shouldBe Status.Ok
      res.size shouldBe 13
      val c001 = res.items.find(_.hcursor.get[String]("id").value == "c-0.01").value
      c001.hcursor.get[Int]("capacity").value shouldBe 400
      c001.hcursor.get[String]("type").value shouldBe "HOERSAAL"
      c001.hcursor.get[Int]("totalSlots").value shouldBe 30
    }

    "compute the occupancy per room from the placements" in withApi { api =>
      val a102 = api.get("/rooms").items.find(_.hcursor.get[String]("id").value == "a-1.02").value
      a102.hcursor.get[Int]("usedSlots").value shouldBe 5
    }

    "return the equipment typed with count" in withApi { api =>
      val b008 = api.get("/rooms").items.find(_.hcursor.get[String]("id").value == "b-0.08").value
      val eq   = b008.hcursor.downField("equipment").focus.value.asArray.value
      val ws   = eq.find(_.hcursor.get[String]("kind").value == "WORKSTATION").value
      ws.hcursor.get[Int]("count").value shouldBe 36
      // JA_NEIN equipment deliberately has no count.
      val c001 = api.get("/rooms").items.find(_.hcursor.get[String]("id").value == "c-0.01").value
      val mic = c001.hcursor.downField("equipment").focus.value.asArray.value
        .find(_.hcursor.get[String]("kind").value == "STANDMIKROFON").value
      mic.hcursor.downField("count").focus.value.isNull shouldBe true
    }

    "search hyphen-insensitively (FR-SF-01)" in withApi { api =>
      api.get("/rooms?q=a2.14").ids shouldBe Vector("a-2.14")
      api.get("/rooms?q=A-2.14").ids shouldBe Vector("a-2.14")
      api.get("/rooms?q=A%202.14").ids shouldBe Vector("a-2.14")
    }

    "search with partial matches" in withApi { api =>
      api.get("/rooms?q=b0").ids shouldBe Vector("b-0.08", "b-0.09")
    }

    "filter by building" in withApi { api =>
      api.get("/rooms?building=B").size shouldBe 4
    }

    "filter by several room types" in withApi { api =>
      api.get("/rooms?type[]=HOERSAAL").size shouldBe 4
      api.get("/rooms?type[]=HOERSAAL&type[]=LABOR").size shouldBe 6
    }

    "filter by equipment, where all must be present" in withApi { api =>
      api.get("/rooms?feature[]=WORKSTATION").ids shouldBe Vector("b-0.08", "b-0.09")
      api.get("/rooms?feature[]=WORKSTATION&feature[]=VIDEOKAMERA").size shouldBe 0
    }

    "filter by minimum capacity" in withApi { api =>
      api.get("/rooms?minCapacity=100").size shouldBe 4
    }

    "combine filters" in withApi { api =>
      api.get("/rooms?type[]=SEMINARRAUM&minCapacity=40").ids shouldBe Vector("c-3.01", "c-3.02", "a-2.14")
    }

    "filter by free day and slot" in withApi { api =>
      // c-0.01 is occupied on Monday in the first slot (e10).
      api.get("/rooms?freeDay=0&freeSlot=0").ids should not contain "c-0.01"
      api.get("/rooms?freeDay=0&freeSlot=1").ids should contain("c-0.01")
    }

    "reject invalid enum values with 400" in withApi { api =>
      val res = api.get("/rooms?type[]=GARTENHAUS")
      res.status shouldBe Status.BadRequest
      res.str("code") shouldBe "VALIDATION_ERROR"
    }

    "reject an invalid freeDay with 400" in withApi { api =>
      api.get("/rooms?freeDay=9").status shouldBe Status.BadRequest
    }
  }

  "GET /rooms/available" should {
    "return only free rooms without includeUnsuitable" in withApi { api =>
      val res = api.get("/rooms/available?sessionId=e5-g1p1&day=0&slot=0")
      res.status shouldBe Status.Ok
      // Software Engineering needs 140 seats; c-0.01 is occupied at this time.
      res.items.map(_.hcursor.downField("room").get[String]("id").value) shouldBe
        Vector("a-1.01", "a-1.02")
      res.strings("status").distinct shouldBe Vector("free")
    }

    "return all rooms with status and reason with includeUnsuitable" in withApi { api =>
      val res = api.get("/rooms/available?sessionId=e5-g1p1&day=0&slot=0&includeUnsuitable=true")
      res.size shouldBe 13
      val occupied = res.items.find(_.hcursor.downField("room").get[String]("id").value == "c-0.01").value
      occupied.hcursor.get[String]("status").value shouldBe "occupied"
      occupied.hcursor.get[String]("occupiedBySessionId").value shouldBe "e10-g1p1"
      occupied.hcursor.get[String]("reason").value should include("belegt durch")

      val tooSmall = res.items.find(_.hcursor.downField("room").get[String]("id").value == "a-2.16").value
      tooSmall.hcursor.get[String]("status").value shouldBe "too_small"
      tooSmall.hcursor.get[String]("reason").value should include("zu klein")
    }

    "mark lab rooms as unsuitable for a lecture" in withApi { api =>
      val res = api.get("/rooms/available?sessionId=e5-g1p1&day=1&slot=5&includeUnsuitable=true")
      val lab = res.items.find(_.hcursor.downField("room").get[String]("id").value == "b-1.20").value
      // Too small outweighs unsuitable - priority occupied > too_small > unsuitable.
      lab.hcursor.get[String]("status").value shouldBe "too_small"
    }

    "respond with 400 without sessionId" in withApi { api =>
      val res = api.get("/rooms/available?day=0&slot=0")
      res.status shouldBe Status.BadRequest
      res.str("message") should include("sessionId")
    }

    "return 404 for an unknown session" in withApi { api =>
      api.get("/rooms/available?sessionId=xx&day=0&slot=0").status shouldBe Status.NotFound
    }

    "reject an invalid slot with 400" in withApi { api =>
      api.get("/rooms/available?sessionId=e5-g1p1&day=0&slot=9").status shouldBe Status.BadRequest
    }
  }

  "GET /rooms/{roomId}/schedule" should {
    "return the occupancy of a room" in withApi { api =>
      val res = api.get("/rooms/a-1.02/schedule?termId=ws2026")
      res.status shouldBe Status.Ok
      val entries = res.opt("entries").asArray.value
      entries should have size 5
      entries.head.hcursor.get[Int]("day").value shouldBe 0
      res.opt("week").isNull shouldBe true
    }

    "restrict by lecture week" in withApi { api =>
      // The project seminar is only in weeks 1 to 3.
      api.get("/rooms/a-2.16/schedule?termId=ws2026&week=2").opt("entries").asArray.value should have size 1
      api.get("/rooms/a-2.16/schedule?termId=ws2026&week=8").opt("entries").asArray.value shouldBe empty
    }

    "respond with 400 without termId" in withApi { api =>
      api.get("/rooms/a-1.02/schedule").status shouldBe Status.BadRequest
    }

    "return 404 for an unknown room" in withApi { api =>
      api.get("/rooms/xx/schedule?termId=ws2026").status shouldBe Status.NotFound
    }
  }
