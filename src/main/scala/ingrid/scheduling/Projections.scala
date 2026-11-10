package ingrid.scheduling

import ingrid.commons.*

/** Derivations from the state: counters, status and calendar projections.
  *
  * Derived values are **never stored** but computed on every read. That way counters cannot get
  * stale, and the demo data does not have to maintain them.
  */
object Projections:

  // ------------------------------------------------------------------ Selection

  /** Sessions of a room, optionally restricted to a term and a lecture week. */
  def roomSessions(s: Snapshot, roomId: String, termId: Option[String], week: Option[Int]): List[Session] =
    s.placedSessions.filter { x =>
      x.placement.flatMap(_.roomId).contains(roomId) &&
        inTerm(s, x, termId) && inWeek(s, x, week)
    }

  def lecturerSessions(s: Snapshot, lecturerId: String, termId: Option[String], week: Option[Int]): List[Session] =
    s.placedSessions.filter { x =>
      s.courseOf(x).exists(_.lecturerIds.contains(lecturerId)) &&
        inTerm(s, x, termId) && inWeek(s, x, week)
    }

  def cohortSessions(s: Snapshot, cohortId: String, termId: Option[String], week: Option[Int]): List[Session] =
    s.placedSessions.filter { x =>
      s.courseOf(x).exists(_.cohortIds.contains(cohortId)) &&
        inTerm(s, x, termId) && inWeek(s, x, week)
    }

  /** All sessions of a cohort, including unscheduled ones. */
  def allCohortSessions(s: Snapshot, cohortId: String): List[Session] =
    s.coursesOf(cohortId).flatMap(c => s.sessionsFor(c.id))

  def planSessions(s: Snapshot, plan: Plan): List[Session] = allCohortSessions(s, plan.cohortId)

  private def inTerm(s: Snapshot, session: Session, termId: Option[String]): Boolean =
    termId.forall(id => s.termOf(session).contains(id))

  /** Without a week the regular weekly plan applies: then every session counts. */
  private def inWeek(s: Snapshot, session: Session, week: Option[Int]): Boolean =
    week.forall(w => s.courseOf(session).exists(c => c.weeks.isEmpty || c.weeks.contains(w)))

  // ------------------------------------------------------------------ Counters

  /** Occupied slots of a room in the term - basis of the occupancy bar. */
  def usedSlots(s: Snapshot, roomId: String, termId: Option[String]): Int =
    roomSessions(s, roomId, termId, None).size

  val totalSlots: Int = Grid.totalSlots

  /** Courses of a lecturer, including unscheduled ones. */
  def lecturerEventCount(s: Snapshot, lecturerId: String): Int =
    s.courses.count(_.lecturerIds.contains(lecturerId))

  def placedCount(sessions: List[Session]): Int = sessions.count(_.placed)

  def conflictCount(s: Snapshot, sessions: List[Session]): Int =
    sessions.count(ConflictRules.hasConflict(s, _))

  /** Status of a course for the `status` filter. */
  def placementStatus(s: Snapshot, course: Course): CoursePlacementStatus =
    val sessions = s.sessionsFor(course.id)
    if sessions.exists(ConflictRules.hasConflict(s, _)) then CoursePlacementStatus.Conflict
    else if sessions.nonEmpty && sessions.forall(_.placed) then CoursePlacementStatus.Placed
    else CoursePlacementStatus.Open

  def hasConflict(s: Snapshot, course: Course): Boolean =
    s.sessionsFor(course.id).exists(ConflictRules.hasConflict(s, _))

  def conflictsOf(s: Snapshot, course: Course): List[Conflict] =
    s.sessionsFor(course.id).flatMap(ConflictRules.conflictsOf(s, _))

  // ------------------------------------------------------------------ Sessions

  def sessionDto(s: Snapshot, session: Session): SessionDto =
    val course = s.courseOf(session)
    val groups = course.map(_.groups).getOrElse(1)
    val parts  = course.map(_.partsPerGroup).getOrElse(1)
    SessionDto(
      id = session.id,
      courseId = session.courseId,
      group = session.group,
      part = session.part,
      label = session.label(groups, parts),
      sws = session.sws,
      placement = session.placement.map(PlacementDto.of(s, _)),
      conflicts = ConflictRules.conflictsOf(s, session)
    )

  // ------------------------------------------------------------------ Calendar

  /** A calendar entry; unscheduled sessions do not appear. */
  def scheduleEntry(s: Snapshot, session: Session): Option[ScheduleEntryDto] =
    for
      placement <- session.placement
      course    <- s.courseOf(session)
    yield ScheduleEntryDto(
      sessionId = session.id,
      courseId = course.id,
      title = course.title,
      abbreviation = course.abbreviation,
      `type` = course.courseType,
      day = placement.day,
      slot = placement.slot,
      room = placement.roomId.flatMap(s.roomById.get).map(RoomRef.of),
      lecturers = course.lecturers
        .sortBy(_.order)
        .flatMap(a => s.lecturerById.get(a.lecturerId))
        .map(LecturerRef.of),
      cohorts = course.cohortIds.flatMap(s.cohortById.get).map(CohortRef.of(s, _)),
      groupLabel = session.label(course.groups, course.partsPerGroup),
      weeks = course.weeks,
      hasConflict = ConflictRules.hasConflict(s, session)
    )

  /** Calendar built from a set of sessions. Sorting: day, slot, title, group. */
  def schedule(
      s: Snapshot,
      sessions: List[Session],
      week: Option[Int],
      unavailable: List[UnavailableTime] = Nil
  ): ScheduleDto =
    val entries = sessions
      .flatMap(scheduleEntry(s, _))
      .sortBy(e => (e.day, e.slot, e.title, e.sessionId))
    ScheduleDto(week, entries, unavailable)

  // ------------------------------------------------------------------ Start page

  def stats(s: Snapshot, termId: Option[String]): (Int, Int, Int, Int) =
    val cohorts = s.cohorts.filter(c => termId.forall(_ == c.termId))
    val plans   = s.plans.filter(p => termId.forall(_ == p.termId))
    (s.rooms.size, s.lecturers.size, cohorts.size, plans.size)
