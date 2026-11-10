package ingrid.scheduling

import cats.effect.IO
import ingrid.commons.*

/** Scheduling, unscheduling and the preview while dragging.
  *
  * Conflicts never prevent scheduling - they are reported in the returned session.
  */
final class SchedulingService(store: Store):

  /** Schedules or moves a session. Without `roomId` the server chooses the room. */
  def place(sessionId: String, request: PlacementRequest): IO[SessionDto] =
    store.mutate { s =>
      val session = s.requireSession(sessionId)
      requireSlot(request.day, request.slot)

      val roomId = request.roomId match
        case Some(id) =>
          s.requireRoom(id)
          Some(id)
        case None =>
          // The chosen room may also be unsuitable; only an explicitly set room has to exist.
          // Without one the server searches for the smallest suitable room.
          ConflictRules.chooseRoom(s, session, request.day, request.slot)

      val placed = session.copy(placement = Some(Placement(request.day, request.slot, roomId)))
      val next   = s.replaceSession(placed)
      (next, Projections.sessionDto(next, placed))
    }

  def unplace(sessionId: String): IO[Unit] =
    store.mutate { s =>
      val session = s.requireSession(sessionId)
      (s.replaceSession(session.copy(placement = None)), ())
    }

  /** Preview for all 30 day/slot combinations - loaded once per drag. */
  def check(request: PlacementCheckRequest): IO[List[PlacementCheckResult]] =
    store.query { s =>
      val session = s.requireSession(request.sessionId)
      s.requireTerm(request.termId)
      Grid.all.toList.map { case DaySlot(day, slot) =>
        val suggested = ConflictRules.chooseRoom(s, session, day, slot)
        PlacementCheckResult(
          day = day,
          slot = slot,
          suggestedRoomId = suggested,
          conflicts = ConflictRules.conflicts(s, session, Placement(day, slot, suggested))
        )
      }
    }

  private def requireSlot(day: Int, slot: Int): Unit =
    if !Grid.validDay(day) then throw ApiError.badRequest("day muss zwischen 0 und 4 liegen")
    if !Grid.validSlot(slot) then throw ApiError.badRequest("slot muss zwischen 0 und 5 liegen")
