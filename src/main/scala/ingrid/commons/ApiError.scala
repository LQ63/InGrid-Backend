package ingrid.commons

/** Domain error with an HTTP status.
  *
  * The status deliberately stays an `Int` so that the domain code stays free of web framework
  * dependencies; the translation into an HTTP response happens in `ingrid.http`.
  */
final case class ApiError(status: Int, code: String, message: String)
    extends RuntimeException(message):
  override def fillInStackTrace(): Throwable = this

object ApiError:
  def notFound(message: String): ApiError   = ApiError(404, "NOT_FOUND", message)
  def badRequest(message: String): ApiError = ApiError(400, "VALIDATION_ERROR", message)
  def conflict(message: String): ApiError   = ApiError(409, "CONFLICT", message)
