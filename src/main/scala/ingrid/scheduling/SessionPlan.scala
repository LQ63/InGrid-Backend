package ingrid.scheduling

import ingrid.commons.*

/** Generation of the sessions of a course.
  *
  * Sessions are not an input field but follow from `groups` and `sws`:
  * `groups * ceil(sws / 2)` sessions. If one of the two changes, sessions are added or removed -
  * existing placements are kept as long as their group and part still exist.
  */
object SessionPlan:

  /** Stable, meaningful ID: `e12-g2p1`. */
  def sessionId(courseId: String, group: Int, part: Int): String = s"$courseId-g${group}p$part"

  /** SWS of part `part`. For 3 SWS that is 2 for the first and 1 for the second part. */
  def partSws(total: BigDecimal, part: Int): BigDecimal =
    val remaining = total - Sws.perSlot * (part - 1)
    if remaining < Sws.perSlot then remaining else Sws.perSlot

  /** Target sessions of a course, keeping existing placements. */
  def regenerate(course: Course, existing: List[Session]): List[Session] =
    val bySlotIndex = existing.map(s => (s.group, s.part) -> s).toMap
    for
      group <- (1 to course.groups).toList
      part  <- (1 to course.partsPerGroup).toList
    yield
      val id = sessionId(course.id, group, part)
      Session(
        id = id,
        courseId = course.id,
        group = group,
        part = part,
        sws = partSws(course.sws, part),
        placement = bySlotIndex.get((group, part)).flatMap(_.placement)
      )

  /** Replaces the sessions of a course in the state. */
  def applyTo(s: Snapshot, course: Course): Snapshot =
    val others  = s.sessions.filterNot(_.courseId == course.id)
    val updated = regenerate(course, s.sessionsFor(course.id))
    s.withSessions(others ++ updated)
