package ingrid.api

import io.circe.Json
import org.http4s.Status
import ingrid.support.ApiSpec

final class PlanRoutesSpec extends ApiSpec:

  private def catalog: Json = jsonOf("type" -> "catalog".j)
  private def copyOf(planId: String): Json = jsonOf("type" -> "copy".j, "planId" -> planId.j)

  "GET /plans" should {
    "return all plans with counters" in withApi { api =>
      val res = api.get("/plans")
      res.ids shouldBe Vector("p1", "p2", "p3")
      val p1 = res.items.head
      p1.hcursor.downField("cohort").get[String]("label").value shouldBe "INF 3"
      p1.hcursor.downField("term").get[String]("id").value shouldBe "ws2026"
      p1.hcursor.get[String]("status").value shouldBe "IN_BEARBEITUNG"
      p1.hcursor.get[Int]("eventCount").value shouldBe 13
      p1.hcursor.get[Int]("placedCount").value shouldBe 5
      // Exactly the conflict that the old demo data already showed.
      p1.hcursor.get[Int]("conflictCount").value shouldBe 1
    }

    "filter by status" in withApi { api =>
      api.get("/plans?status=ZUR_FREIGABE").ids shouldBe Vector("p3")
    }

    "filter by cohort" in withApi { api =>
      api.get("/plans?cohortId=winf1").ids shouldBe Vector("p2")
    }

    "return only finished terms with past=true" in withApi { api =>
      // Both terms are still running on the reference date 2026-11-08.
      api.get("/plans?past=true").size shouldBe 0
    }

    "reject an invalid status with 400" in withApi { api =>
      api.get("/plans?status=IRGENDWAS").status shouldBe Status.BadRequest
    }
  }

  "POST /plans" should {
    "create a plan from the catalog without scheduling anything" in withApi { api =>
      val res = api.post("/plans", jsonOf("termId" -> "ws2026".j, "cohortId" -> "inf1".j, "source" -> catalog))
      res.status shouldBe Status.Created
      res.str("id") shouldBe "p4"
      res.int("eventCount") shouldBe 6
      res.int("placedCount") shouldBe 0
      api.get("/cohorts/inf1").str("planId") shouldBe "p4"
    }

    "reject a second plan for the same cohort with 409" in withApi { api =>
      val res = api.post("/plans", jsonOf("termId" -> "ws2026".j, "cohortId" -> "inf3".j, "source" -> catalog))
      res.status shouldBe Status.Conflict
    }

    "reject a cohort from a different term with 400" in withApi { api =>
      api.post("/plans", jsonOf("termId" -> "ss2027".j, "cohortId" -> "inf1".j, "source" -> catalog)).status shouldBe
        Status.BadRequest
    }

    "copy a plan from a template, including times and rooms" in withApi { api =>
      val res = api.post("/plans", jsonOf("termId" -> "ws2026".j, "cohortId" -> "inf1".j, "source" -> copyOf("p1")))
      res.status shouldBe Status.Created
      // The 9 courses of inf3 are added to the 5 own ones.
      val courses = api.get("/plans/p4/courses")
      courses.size shouldBe 14
      // Placements of the template are taken over.
      res.int("placedCount") should be > 0
    }

    "keep the lecture-exercise link with new IDs when copying" in withApi { api =>
      api.post("/plans", jsonOf("termId" -> "ws2026".j, "cohortId" -> "inf1".j, "source" -> copyOf("p1")))
      val tree = api.get("/plans/p4/courses?tree=true")
      // Among the copies there must be a lecture with exactly one child.
      val withChildren = tree.items.filter(_.hcursor.downField("children").focus.value.asArray.value.nonEmpty)
      withChildren.size should be >= 4
      val anyChild = withChildren.head.hcursor.downField("children").focus.value.asArray.value.head
      anyChild.hcursor.get[String]("parentId").value shouldBe
        withChildren.head.hcursor.get[String]("id").value
    }

    "reject an unknown template with 404" in withApi { api =>
      api.post("/plans", jsonOf("termId" -> "ws2026".j, "cohortId" -> "inf1".j, "source" -> copyOf("pX"))).status shouldBe
        Status.NotFound
    }

    "reject an unknown source with 400" in withApi { api =>
      val bad = jsonOf("termId" -> "ws2026".j, "cohortId" -> "inf1".j, "source" -> jsonOf("type" -> "zauber".j))
      api.post("/plans", bad).status shouldBe Status.BadRequest
    }
  }

  "GET /plans/{id}/courses" should {
    "return all courses of the plan, including unscheduled ones" in withApi { api =>
      api.get("/plans/p1/courses").size shouldBe 9
    }

    "nest with tree=true" in withApi { api =>
      api.get("/plans/p1/courses?tree=true").size shouldBe 5
    }

    "return 404 for an unknown plan" in withApi { api =>
      api.get("/plans/xx/courses").status shouldBe Status.NotFound
    }
  }

  "GET /plans/{id}/export.csv" should {
    "return a semicolon-separated file with UTF-8 BOM" in withApi { api =>
      val res = api.get("/plans/p1/export.csv")
      res.status shouldBe Status.Ok
      // Checked at byte level: EF BB BF is the UTF-8 BOM, so that Excel recognizes the umlauts.
      res.bytes.take(3) shouldBe Array(0xef.toByte, 0xbb.toByte, 0xbf.toByte)
      val lines = res.raw.stripPrefix("﻿").split("\r\n")
      lines.head.split(";") should contain("Gehört zu")
      // Header line plus one record per session of the cohort.
      lines.length shouldBe 14
    }

    "set file name and content type in the header" in withApi { api =>
      val res = api.get("/plans/p1/export.csv")
      res.header("Content-Disposition").value shouldBe
        """attachment; filename="INF3_WiSe2026-27.csv""""
      res.header("Content-Type").value shouldBe "text/csv; charset=UTF-8"
    }

    "name the lecture in the column 'Gehört zu'" in withApi { api =>
      val res = api.get("/plans/p1/export.csv")
      res.raw should include("Algorithmen und Datenstrukturen")
    }

    "return 404 for an unknown plan" in withApi { api =>
      api.get("/plans/xx/export.csv").status shouldBe Status.NotFound
    }
  }
