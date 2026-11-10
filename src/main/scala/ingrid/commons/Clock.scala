package ingrid.commons

import java.time.{LocalDate, OffsetDateTime, ZoneId}
import java.time.format.DateTimeFormatter

/** Timestamp for `updatedAt` and the reference date for "past terms".
  *
  * Encapsulated as an object so that tests can inject a fixed time without the slices reading the
  * system clock directly.
  */
trait Clock:
  def now: String
  def today: String

object Clock:

  private val zone = ZoneId.of("Europe/Berlin")

  /** System clock, ISO-8601 with zone offset - as in the demo data. */
  object System extends Clock:
    def now: String =
      OffsetDateTime.now(zone).format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssxxx"))
    def today: String = LocalDate.now(zone).toString

  /** Fixed time for tests. */
  final case class Fixed(now: String, today: String) extends Clock
