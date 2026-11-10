package ingrid.bdd

import io.circe.{Json, ACursor}
import io.circe.parser.parse
import io.cucumber.scala.{EN, ScalaDsl}
import org.http4s.Method
import org.scalatest.matchers.should.Matchers

/** Generic steps that drive the REST API in-process and inspect the JSON response.
  *
  * Paths are written relative to the base URL `/api/v1`. JSON fields are addressed with a dotted
  * path, where a number selects an array element, e.g. `placement.room.id` or `0.status`.
  */
final class ApiSteps(world: World) extends ScalaDsl with EN with Matchers:

  // ------------------------------------------------------------------ Requests

  Given("""the demo data is loaded""") { () =>
    // A fresh World always starts from the demo data; touching the store makes that explicit.
    world.store
  }

  When("""I request {string}""") { (path: String) =>
    world.send(Method.GET, path)
  }

  When("""I delete {string}""") { (path: String) =>
    world.send(Method.DELETE, path)
  }

  When("""I {word} {string} with:""") { (verb: String, path: String, body: String) =>
    val method = verb.toUpperCase match
      case "POST"  => Method.POST
      case "PUT"   => Method.PUT
      case "PATCH" => Method.PATCH
      case other   => fail(s"Unsupported HTTP verb with body: $other")
    val json = parse(body).fold(e => fail(s"Step body is not valid JSON: ${e.message}"), identity)
    world.send(method, path, Some(json))
  }

  // ------------------------------------------------------------------ Status and errors

  Then("""the response status is {int}""") { (status: Int) =>
    withClue(world.response.raw) { world.response.status.code shouldBe status }
  }

  Then("""the error code is {string}""") { (code: String) =>
    string("code") shouldBe code
  }

  Then("""the error message contains {string}""") { (text: String) =>
    string("message") should include(text)
  }

  // ------------------------------------------------------------------ JSON fields

  Then("""the field {string} is {string}""") { (path: String, value: String) =>
    string(path) shouldBe value
  }

  Then("""the field {string} is the number {int}""") { (path: String, value: Int) =>
    field(path).as[Int].fold(e => fail(s"$path is not a number: ${e.message}"), identity) shouldBe value
  }

  Then("""the field {string} is null""") { (path: String) =>
    field(path).focus.getOrElse(Json.Null) shouldBe Json.Null
  }

  Then("""the field {string} is true""") { (path: String) =>
    field(path).focus shouldBe Some(Json.True)
  }

  Then("""the field {string} is false""") { (path: String) =>
    field(path).focus shouldBe Some(Json.False)
  }

  Then("""the field {string} matches {string}""") { (path: String, regex: String) =>
    string(path) should fullyMatch regex regex
  }

  Then("""the field {string} contains {int} entries""") { (path: String, count: Int) =>
    array(field(path)) should have size count
  }

  // ------------------------------------------------------------------ Lists

  Then("""the response contains {int} entries""") { (count: Int) =>
    array(root) should have size count
  }

  Then("""the response lists the ids {string}""") { (ids: String) =>
    idsOf(root) shouldBe csv(ids)
  }

  Then("""the response lists the ids {string} in any order""") { (ids: String) =>
    idsOf(root).sorted shouldBe csv(ids).sorted
  }

  Then("""the response contains the id {string}""") { (id: String) =>
    idsOf(root) should contain(id)
  }

  Then("""the response does not contain the id {string}""") { (id: String) =>
    idsOf(root) should not contain id
  }

  Then("""the values of {string} are {string}""") { (path: String, values: String) =>
    array(root).map(e => stringAt(e.hcursor, path)) shouldBe csv(values)
  }

  Then("""every entry has the field {string} set to {string}""") { (path: String, value: String) =>
    array(root).map(e => stringAt(e.hcursor, path)).distinct shouldBe Vector(value)
  }

  Then("""the entry with {string} {string} has the field {string} set to {string}""") {
    (keyPath: String, key: String, path: String, value: String) =>
      stringAt(entry(keyPath, key).hcursor, path) shouldBe value
  }

  // ------------------------------------------------------------------ Conflicts

  Then("""the conflicts contain {string}""") { (code: String) =>
    conflictCodes should contain(code)
  }

  Then("""the conflicts do not contain {string}""") { (code: String) =>
    conflictCodes should not contain code
  }

  Then("""there are no conflicts""") { () =>
    conflictCodes shouldBe empty
  }

  Then("""the conflict {string} says {string}""") { (code: String, message: String) =>
    val messages = array(field("conflicts"))
      .filter(c => stringAt(c.hcursor, "code") == code)
      .map(c => stringAt(c.hcursor, "message"))
    messages should contain(message)
  }

  // ------------------------------------------------------------------ Raw body and headers

  Then("""the body contains {string}""") { (text: String) =>
    world.response.raw should include(text)
  }

  Then("""the body does not contain {string}""") { (text: String) =>
    world.response.raw should not include text
  }

  Then("""the header {string} is {string}""") { (name: String, value: String) =>
    world.response.header(name) shouldBe Some(value)
  }

  // ------------------------------------------------------------------ Helpers

  private def root: ACursor = world.response.json.hcursor

  private def field(path: String): ACursor = navigate(root, path)

  private def navigate(start: ACursor, path: String): ACursor =
    path.split('.').foldLeft(start) { (cursor, segment) =>
      segment.toIntOption.fold(cursor.downField(segment))(i => cursor.downN(i))
    }

  private def stringAt(start: ACursor, path: String): String =
    val cursor = navigate(start, path)
    cursor.focus match
      case Some(json) if json.isString => json.asString.get
      case Some(json)                  => json.noSpaces
      case None                        => fail(s"Field '$path' not found in ${world.response.raw}")

  private def string(path: String): String = stringAt(root, path)

  private def array(cursor: ACursor): Vector[Json] =
    cursor.focus.flatMap(_.asArray).getOrElse(fail(s"Expected an array in ${world.response.raw}"))

  private def idsOf(cursor: ACursor): Vector[String] = array(cursor).map(e => stringAt(e.hcursor, "id"))

  private def entry(keyPath: String, key: String): Json =
    array(root)
      .find(e => navigate(e.hcursor, keyPath).focus.flatMap(_.asString).contains(key))
      .getOrElse(fail(s"No entry with $keyPath = $key in ${world.response.raw}"))

  private def conflictCodes: Vector[String] =
    field("conflicts").focus.flatMap(_.asArray).getOrElse(Vector.empty).map(c => stringAt(c.hcursor, "code"))

  private def csv(s: String): Vector[String] =
    s.split(",").map(_.trim).filter(_.nonEmpty).toVector
