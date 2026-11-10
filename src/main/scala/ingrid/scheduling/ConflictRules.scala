package ingrid.scheduling

import ingrid.commons.*

/** Pure scheduling rules: room suitability, room choice and conflict detection.
  *
  * This is the public, side-effect-free interface of the scheduling slice; other slices access the
  * planning logic exclusively through it.
  *
  * Two principles from the specification:
  *   - Conflicts are **soft constraints**. They never prevent scheduling, they are reported.
  *   - Conflicts only apply when the **lecture weeks overlap**. A block course in weeks 1-3
  *     does not collide with a course in week 8.
  */
object ConflictRules:

  /** Rooms in which teaching takes place at all.
    *
    * The API specification does not define room suitability; it only knows the status
    * `unsuitable` and the code `ROOM_UNSUITABLE`. This mapping is therefore an assumption,
    * derived from the old rule ("lab only in a lab or PC pool") and the list of room types in
    * the domain model.
    */
  val teachingRoomTypes: Set[RoomType] =
    Set(RoomType.Hoersaal, RoomType.Seminarraum, RoomType.PcPool, RoomType.Terminalpool, RoomType.Labor)

  /** Course types that need a lab or pool room. */
  val labCourseTypes: Set[CourseType] =
    Set(CourseType.Praktikum, CourseType.PraktischeUebung)

  private val labRoomTypes: Set[RoomType] =
    Set(RoomType.Labor, RoomType.PcPool, RoomType.Terminalpool)

  def suitable(room: Room, courseType: CourseType): Boolean =
    if !teachingRoomTypes.contains(room.kind) then false
    else if labCourseTypes.contains(courseType) then labRoomTypes.contains(room.kind)
    else room.kind != RoomType.Labor

  def tooSmall(room: Room, participants: Option[Int]): Boolean =
    participants.exists(room.capacity < _)

  /** Other scheduled sessions at the same time, in the same term, with overlapping weeks. */
  def collidingAt(s: Snapshot, session: Session, day: Int, slot: Int): List[Session] =
    val course = s.courseOf(session)
    val term   = course.flatMap(s.termOf)
    val weeks  = course.map(s.effectiveWeeks).getOrElse(Nil)

    s.placedSessions.filter { other =>
      other.id != session.id &&
        other.placement.exists(p => p.day == day && p.slot == slot) &&
        s.termOf(other) == term &&
        s.courseOf(other).exists(oc => Weeks.overlap(weeks, s.effectiveWeeks(oc)))
    }

  /** Rooms that are already occupied by another session at this time. */
  def occupiedRoomIds(s: Snapshot, session: Session, day: Int, slot: Int): Set[String] =
    collidingAt(s, session, day, slot).flatMap(_.placement.flatMap(_.roomId)).toSet

  /** Smallest suitable free room.
    *
    * An already assigned room is kept as long as it still fits (free, suitable, large enough).
    * Otherwise the room with the smallest sufficient capacity.
    */
  def chooseRoom(s: Snapshot, session: Session, day: Int, slot: Int): Option[String] =
    s.courseOf(session).flatMap { course =>
      val occupied     = occupiedRoomIds(s, session, day, slot)
      val participants = course.expectedParticipants

      def fits(room: Room): Boolean =
        !occupied.contains(room.id) &&
          suitable(room, course.courseType) &&
          !tooSmall(room, participants)

      val keepCurrent = session.placement.flatMap(_.roomId).flatMap(s.roomById.get).filter(fits)

      keepCurrent
        .orElse(s.rooms.filter(fits).sortBy(r => (r.capacity, r.id)).headOption)
        .map(_.id)
    }

  /** Conflicts of a concrete placement - in the order of the `ConflictCode` cases. */
  def conflicts(s: Snapshot, session: Session, placement: Placement): List[Conflict] =
    s.courseOf(session).fold(Nil) { course =>
      val others = collidingAt(s, session, placement.day, placement.slot)
      val room   = placement.roomId.flatMap(s.roomById.get)
      val weeks  = s.effectiveWeeks(course)

      val unavailable =
        for
          assignment <- course.lecturers
          lecturer   <- s.lecturerById.get(assignment.lecturerId).toList
          blocked    <- lecturer.unavailable
          if blocked.day == placement.day && blocked.slot == placement.slot
          if appliesInWeeks(s, course, blocked, weeks)
        yield Conflict(
          ConflictCode.LecturerUnavailable,
          s"${lecturer.lastName} ist ${dayName(placement.day)} ${timeRange(s, placement.slot)} " +
            s"nicht verfügbar${blocked.reason.fold("")(r => s" ($r)")}",
          None
        )

      val doubleBooked =
        for
          other      <- others
          otherCourse <- s.courseOf(other).toList
          shared     <- course.lecturerIds.filter(otherCourse.lecturerIds.contains)
          lecturer   <- s.lecturerById.get(shared).toList
        yield Conflict(
          ConflictCode.LecturerDoubleBooked,
          s"${lecturer.lastName} hält zeitgleich \"${otherCourse.title}\"",
          Some(other.id)
        )

      // Parallel groups of the same course are different students and therefore not a
      // cohort conflict (stated explicitly in the specification).
      val cohortOverlap =
        for
          other       <- others
          if other.courseId != session.courseId
          otherCourse <- s.courseOf(other).toList
          shared      <- course.cohortIds.filter(otherCourse.cohortIds.contains)
          cohort      <- s.cohortById.get(shared).toList
        yield Conflict(
          ConflictCode.CohortOverlap,
          s"Überschneidung mit \"${otherCourse.title}\" in ${cohortLabel(s, cohort)}",
          Some(other.id)
        )

      val roomDoubleBooked =
        for
          r           <- room.toList
          other       <- others
          if other.placement.flatMap(_.roomId).contains(r.id)
          otherCourse <- s.courseOf(other).toList
        yield Conflict(
          ConflictCode.RoomDoubleBooked,
          s"Raum ${r.name} ist zeitgleich durch \"${otherCourse.title}\" belegt",
          Some(other.id)
        )

      val roomTooSmall =
        for
          r <- room.toList
          p <- course.expectedParticipants.toList
          if r.capacity < p
        yield Conflict(
          ConflictCode.RoomTooSmall,
          s"Raum ${r.name} zu klein (${r.capacity} Plätze, $p TN)",
          None
        )

      val roomUnsuitable =
        for r <- room.toList if !suitable(r, course.courseType)
        yield Conflict(
          ConflictCode.RoomUnsuitable,
          s"Raum ${r.name} (${r.kind.code}) ist für ${course.courseType.code} nicht geeignet",
          None
        )

      val noRoom =
        if placement.roomId.isEmpty then
          List(
            Conflict(
              ConflictCode.NoRoom,
              course.expectedParticipants.fold("Kein passender freier Raum verfügbar")(p =>
                s"Kein passender freier Raum für $p TN verfügbar"
              ),
              None
            )
          )
        else Nil

      unavailable ++ doubleBooked ++ cohortOverlap ++ roomDoubleBooked ++ roomTooSmall ++
        roomUnsuitable ++ noRoom
    }

  /** Conflicts of a session at its current position (empty if not scheduled). */
  def conflictsOf(s: Snapshot, session: Session): List[Conflict] =
    session.placement.fold(Nil)(conflicts(s, session, _))

  def hasConflict(s: Snapshot, session: Session): Boolean = conflictsOf(s, session).nonEmpty

  /** Status of a room for the dropdown in the detail panel.
    *
    * Priority when several reasons apply: `occupied` > `too_small` > `unsuitable`.
    */
  def availabilityStatus(
      room: Room,
      course: Course,
      occupied: Set[String]
  ): RoomAvailabilityStatus =
    if occupied.contains(room.id) then RoomAvailabilityStatus.Occupied
    else if tooSmall(room, course.expectedParticipants) then RoomAvailabilityStatus.TooSmall
    else if !suitable(room, course.courseType) then RoomAvailabilityStatus.Unsuitable
    else RoomAvailabilityStatus.Free

  /** An unavailable time without dates applies to the whole term; with dates only in the weeks
    * that overlap with the date range.
    */
  private def appliesInWeeks(
      s: Snapshot,
      course: Course,
      blocked: UnavailableTime,
      weeks: List[Int]
  ): Boolean =
    if blocked.startDate.isEmpty && blocked.endDate.isEmpty then true
    else
      val termWeeks = s.termOf(course).map(s.weeksOf).getOrElse(Nil)
      termWeeks.filter(w => weeks.isEmpty || weeks.contains(w.week)).exists { w =>
        // ISO date strings can be compared lexicographically.
        val from = blocked.startDate.getOrElse(w.startDate)
        val to   = blocked.endDate.getOrElse(w.endDate)
        from <= w.endDate && to >= w.startDate
      }

  private def cohortLabel(s: Snapshot, cohort: Cohort): String =
    s.programById
      .get(cohort.programId)
      .fold(cohort.id)(p => s"${p.abbreviation} ${cohort.semester}")

  private def dayName(day: Int): String =
    Grid.dayNames.lift(day).getOrElse(s"Tag $day")

  private def timeRange(s: Snapshot, slot: Int): String =
    s.timeslot(slot).fold(s"Slot $slot")(t => s"${t.start}-${t.end}")
