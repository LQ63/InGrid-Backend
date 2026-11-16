package ingrid.persistence

import cats.effect.IO
import cats.syntax.apply.*
import cats.syntax.functor.*
import doobie.*
import doobie.implicits.*
import ingrid.commons.*

/** PostgreSQL implementation of the persistence port (ADR-0008).
  *
  * `load` reads the whole state in one transaction, `save` rewrites it in one transaction. The
  * rewrite is deliberately a full overwrite: the state of one faculty is a few hundred rows, and
  * an overwrite cannot drift from the snapshot the way an incremental diff could. If write
  * latency ever becomes visible, `save` is the single place to replace - the port already
  * receives the previous snapshot for that purpose.
  */
final class PostgresRepository(xa: Transactor[IO]) extends SnapshotRepository:

  def load(scope: Scope): IO[Option[Snapshot]] = Queries.load.transact(xa)

  def save(previous: Snapshot, next: Snapshot): IO[Unit] = Queries.overwrite(next).transact(xa)

/** The SQL. Rows are mapped through tuples so that every column sits visibly next to its field. */
private object Queries:

  import Rows.given

  // ---------------------------------------------------------------- Reading

  /** An empty `terms` table means the database has never been filled - the caller then imports
    * the demo data. Master data always contains at least one term.
    */
  // A `def`: as a `val` it would be initialized before the queries it composes and read them as
  // null. Building the program per call costs nothing - it is a description, not a connection.
  def load: ConnectionIO[Option[Snapshot]] =
    for
      terms      <- readTerms
      weeks      <- readWeeks
      timeslots  <- readTimeslots
      programs   <- readPrograms
      rooms      <- readRooms
      lecturers  <- readLecturers
      cohorts    <- readCohorts
      plans      <- readPlans
      courses    <- readCourses
      sessions   <- readSessions
    yield Option.when(terms.nonEmpty)(
      Snapshot(terms, weeks, timeslots, programs, rooms, lecturers, cohorts, plans, courses, sessions)
    )

  private val readTerms: ConnectionIO[List[Term]] =
    sql"select id, kind, start_year, start_date, end_date, label from terms order by ord"
      .query[(String, TermType, Int, String, String, String)]
      .to[List]
      .map(_.map { case (id, kind, year, start, end, label) =>
        Term(id, kind, year, start, end, label)
      })

  private val readWeeks: ConnectionIO[Map[String, List[Week]]] =
    sql"""select term_id, week, calendar_week, start_date, end_date
          from term_weeks order by term_id, ord"""
      .query[(String, Int, Int, String, String)]
      .to[List]
      .map(_.groupMap(_._1) { case (_, week, calendarWeek, start, end) =>
        Week(week, calendarWeek, start, end)
      })

  private val readTimeslots: ConnectionIO[List[Timeslot]] =
    sql"select slot, start_time, end_time from timeslots order by ord"
      .query[(Int, String, String)]
      .to[List]
      .map(_.map { case (slot, start, end) => Timeslot(slot, start, end) })

  private val readPrograms: ConnectionIO[List[Program]] =
    sql"select id, name, abbreviation from programs order by ord"
      .query[(String, String, String)]
      .to[List]
      .map(_.map { case (id, name, abbreviation) => Program(id, name, abbreviation) })

  private val readEquipment: ConnectionIO[Map[String, List[RoomEquipment]]] =
    sql"select room_id, kind, item_count from room_equipment order by room_id, ord"
      .query[(String, EquipmentType, Option[Int])]
      .to[List]
      .map(_.groupMap(_._1) { case (_, kind, count) => RoomEquipment(kind, count) })

  private val readRooms: ConnectionIO[List[Room]] =
    for
      equipment <- readEquipment
      rooms <- sql"select id, name, building, kind, managed, department from rooms order by ord"
        .query[(String, String, Building, RoomType, Boolean, Option[String])]
        .to[List]
    yield rooms.map { case (id, name, building, kind, managed, department) =>
      Room(id, name, building, kind, equipment.getOrElse(id, Nil), managed, department)
    }

  private val readUnavailable: ConnectionIO[Map[String, List[UnavailableTime]]] =
    sql"""select lecturer_id, day, slot, start_date, end_date, reason
          from lecturer_unavailable order by lecturer_id, ord"""
      .query[(String, Int, Int, Option[String], Option[String], Option[String])]
      .to[List]
      .map(_.groupMap(_._1) { case (_, day, slot, start, end, reason) =>
        UnavailableTime(day, slot, start, end, reason)
      })

  private val readLecturers: ConnectionIO[List[Lecturer]] =
    for
      unavailable <- readUnavailable
      lecturers <- sql"""select id, first_name, last_name, title, academic_degree, department, status
                         from lecturers order by ord"""
        .query[(String, Option[String], String, Option[String], Option[String], Option[String], LecturerStatus)]
        .to[List]
    yield lecturers.map { case (id, firstName, lastName, title, degree, department, status) =>
      Lecturer(id, firstName, lastName, title, degree, department, status, unavailable.getOrElse(id, Nil))
    }

  private val readCohorts: ConnectionIO[List[Cohort]] =
    sql"select id, program_id, semester, term_id, students from cohorts order by ord"
      .query[(String, String, Int, String, Option[Int])]
      .to[List]
      .map(_.map { case (id, programId, semester, termId, students) =>
        Cohort(id, programId, semester, termId, students)
      })

  private val readPlans: ConnectionIO[List[Plan]] =
    sql"select id, cohort_id, term_id, status, updated_at from plans order by ord"
      .query[(String, String, String, PlanStatus, String)]
      .to[List]
      .map(_.map { case (id, cohortId, termId, status, updatedAt) =>
        Plan(id, cohortId, termId, status, updatedAt)
      })

  private val readCourseWeeks: ConnectionIO[Map[String, List[Int]]] =
    sql"select course_id, week from course_weeks order by course_id, ord"
      .query[(String, Int)]
      .to[List]
      .map(_.groupMap(_._1)(_._2))

  private val readCourseCohorts: ConnectionIO[Map[String, List[String]]] =
    sql"select course_id, cohort_id from course_cohorts order by course_id, ord"
      .query[(String, String)]
      .to[List]
      .map(_.groupMap(_._1)(_._2))

  private val readCourseLecturers: ConnectionIO[Map[String, List[LecturerAssignment]]] =
    sql"""select course_id, lecturer_id, sws_share, assignment_order, responsible
          from course_lecturers order by course_id, ord"""
      .query[(String, String, Option[BigDecimal], Int, Boolean)]
      .to[List]
      .map(_.groupMap(_._1) { case (_, lecturerId, share, order, responsible) =>
        LecturerAssignment(lecturerId, share, order, responsible)
      })

  private val readCourses: ConnectionIO[List[Course]] =
    for
      weeks     <- readCourseWeeks
      cohortIds <- readCourseCohorts
      lecturers <- readCourseLecturers
      courses <- sql"""select id, number, title, abbreviation, course_type, sws, group_count, kind,
                              expected_participants, max_participants, language, parent_id
                       from courses order by ord"""
        .query[
          (
              String,
              Option[String],
              String,
              Option[String],
              CourseType,
              BigDecimal,
              Int,
              CourseKind,
              Option[Int],
              Option[Int],
              Language,
              Option[String]
          )
        ]
        .to[List]
    yield courses.map {
      case (id, number, title, abbr, courseType, sws, groups, kind, expected, max, language, parentId) =>
        Course(
          id = id,
          number = number,
          title = title,
          abbreviation = abbr,
          courseType = courseType,
          sws = sws,
          groups = groups,
          kind = kind,
          weeks = weeks.getOrElse(id, Nil),
          expectedParticipants = expected,
          maxParticipants = max,
          language = language,
          lecturers = lecturers.getOrElse(id, Nil),
          cohortIds = cohortIds.getOrElse(id, Nil),
          parentId = parentId
        )
    }

  private val readSessions: ConnectionIO[List[Session]] =
    sql"""select id, course_id, group_no, part, sws, day, slot, room_id
          from sessions order by ord"""
      .query[(String, String, Int, Int, BigDecimal, Option[Int], Option[Int], Option[String])]
      .to[List]
      .map(_.map { case (id, courseId, group, part, sws, day, slot, roomId) =>
        val placement = (day, slot) match
          case (Some(d), Some(s)) => Some(Placement(d, s, roomId))
          case _                  => None
        Session(id, courseId, group, part, sws, placement)
      })

  // ---------------------------------------------------------------- Writing

  /** Replaces the complete state. `truncate` lists every table, so no cascade is needed. */
  def overwrite(s: Snapshot): ConnectionIO[Unit] =
    truncateAll *>
      insertTerms.updateMany(termRows(s)) *>
      insertTermWeeks.updateMany(weekRows(s)) *>
      insertTimeslots.updateMany(timeslotRows(s)) *>
      insertPrograms.updateMany(programRows(s)) *>
      insertRooms.updateMany(roomRows(s)) *>
      insertRoomEquipment.updateMany(equipmentRows(s)) *>
      insertLecturers.updateMany(lecturerRows(s)) *>
      insertUnavailable.updateMany(unavailableRows(s)) *>
      insertCohorts.updateMany(cohortRows(s)) *>
      insertPlans.updateMany(planRows(s)) *>
      insertCourses.updateMany(courseRows(s)) *>
      insertCourseWeeks.updateMany(courseWeekRows(s)) *>
      insertCourseCohorts.updateMany(courseCohortRows(s)) *>
      insertCourseLecturers.updateMany(courseLecturerRows(s)) *>
      insertSessions.updateMany(sessionRows(s)).void

  private val truncateAll: ConnectionIO[Int] =
    sql"""truncate table
            sessions, course_lecturers, course_cohorts, course_weeks, courses,
            plans, cohorts, lecturer_unavailable, lecturers, room_equipment, rooms,
            programs, timeslots, term_weeks, terms""".update.run

  private val insertTerms =
    Update[(String, Int, TermType, Int, String, String, String)](
      "insert into terms (id, ord, kind, start_year, start_date, end_date, label) values (?,?,?,?,?,?,?)"
    )

  private def termRows(s: Snapshot) = s.terms.zipWithIndex.map { (t, i) =>
    (t.id, i, t.kind, t.startYear, t.startDate, t.endDate, t.label)
  }

  private val insertTermWeeks =
    Update[(String, Int, Int, Int, String, String)](
      "insert into term_weeks (term_id, ord, week, calendar_week, start_date, end_date) values (?,?,?,?,?,?)"
    )

  private def weekRows(s: Snapshot) = s.weeks.toList.flatMap { (termId, ws) =>
    ws.zipWithIndex.map { (w, i) => (termId, i, w.week, w.calendarWeek, w.startDate, w.endDate) }
  }

  private val insertTimeslots =
    Update[(Int, Int, String, String)](
      "insert into timeslots (slot, ord, start_time, end_time) values (?,?,?,?)"
    )

  private def timeslotRows(s: Snapshot) = s.timeslots.zipWithIndex.map { (t, i) =>
    (t.slot, i, t.start, t.end)
  }

  private val insertPrograms =
    Update[(String, Int, String, String)](
      "insert into programs (id, ord, name, abbreviation) values (?,?,?,?)"
    )

  private def programRows(s: Snapshot) = s.programs.zipWithIndex.map { (p, i) =>
    (p.id, i, p.name, p.abbreviation)
  }

  private val insertRooms =
    Update[(String, Int, String, Building, RoomType, Boolean, Option[String])](
      "insert into rooms (id, ord, name, building, kind, managed, department) values (?,?,?,?,?,?,?)"
    )

  private def roomRows(s: Snapshot) = s.rooms.zipWithIndex.map { (r, i) =>
    (r.id, i, r.name, r.building, r.kind, r.managed, r.department)
  }

  private val insertRoomEquipment =
    Update[(String, Int, EquipmentType, Option[Int])](
      "insert into room_equipment (room_id, ord, kind, item_count) values (?,?,?,?)"
    )

  private def equipmentRows(s: Snapshot) = s.rooms.flatMap { r =>
    r.equipment.zipWithIndex.map { (e, i) => (r.id, i, e.kind, e.count) }
  }

  private val insertLecturers =
    Update[(String, Int, Option[String], String, Option[String], Option[String], Option[String], LecturerStatus)](
      """insert into lecturers (id, ord, first_name, last_name, title, academic_degree, department, status)
         values (?,?,?,?,?,?,?,?)"""
    )

  private def lecturerRows(s: Snapshot) = s.lecturers.zipWithIndex.map { (l, i) =>
    (l.id, i, l.firstName, l.lastName, l.title, l.academicDegree, l.department, l.status)
  }

  private val insertUnavailable =
    Update[(String, Int, Int, Int, Option[String], Option[String], Option[String])](
      """insert into lecturer_unavailable (lecturer_id, ord, day, slot, start_date, end_date, reason)
         values (?,?,?,?,?,?,?)"""
    )

  private def unavailableRows(s: Snapshot) = s.lecturers.flatMap { l =>
    l.unavailable.zipWithIndex.map { (u, i) => (l.id, i, u.day, u.slot, u.startDate, u.endDate, u.reason) }
  }

  private val insertCohorts =
    Update[(String, Int, String, Int, String, Option[Int])](
      "insert into cohorts (id, ord, program_id, semester, term_id, students) values (?,?,?,?,?,?)"
    )

  private def cohortRows(s: Snapshot) = s.cohorts.zipWithIndex.map { (c, i) =>
    (c.id, i, c.programId, c.semester, c.termId, c.students)
  }

  private val insertPlans =
    Update[(String, Int, String, String, PlanStatus, String)](
      "insert into plans (id, ord, cohort_id, term_id, status, updated_at) values (?,?,?,?,?,?)"
    )

  private def planRows(s: Snapshot) = s.plans.zipWithIndex.map { (p, i) =>
    (p.id, i, p.cohortId, p.termId, p.status, p.updatedAt)
  }

  private val insertCourses =
    Update[
      (
          String,
          Int,
          Option[String],
          String,
          Option[String],
          CourseType,
          BigDecimal,
          Int,
          CourseKind,
          Option[Int],
          Option[Int],
          Language,
          Option[String]
      )
    ](
      """insert into courses (id, ord, number, title, abbreviation, course_type, sws, group_count,
                             kind, expected_participants, max_participants, language, parent_id)
         values (?,?,?,?,?,?,?,?,?,?,?,?,?)"""
    )

  private def courseRows(s: Snapshot) = s.courses.zipWithIndex.map { (c, i) =>
    (
      c.id,
      i,
      c.number,
      c.title,
      c.abbreviation,
      c.courseType,
      c.sws,
      c.groups,
      c.kind,
      c.expectedParticipants,
      c.maxParticipants,
      c.language,
      c.parentId
    )
  }

  private val insertCourseWeeks =
    Update[(String, Int, Int)]("insert into course_weeks (course_id, ord, week) values (?,?,?)")

  private def courseWeekRows(s: Snapshot) = s.courses.flatMap { c =>
    c.weeks.zipWithIndex.map { (w, i) => (c.id, i, w) }
  }

  private val insertCourseCohorts =
    Update[(String, Int, String)](
      "insert into course_cohorts (course_id, ord, cohort_id) values (?,?,?)"
    )

  private def courseCohortRows(s: Snapshot) = s.courses.flatMap { c =>
    c.cohortIds.zipWithIndex.map { (id, i) => (c.id, i, id) }
  }

  private val insertCourseLecturers =
    Update[(String, Int, String, Option[BigDecimal], Int, Boolean)](
      """insert into course_lecturers (course_id, ord, lecturer_id, sws_share, assignment_order, responsible)
         values (?,?,?,?,?,?)"""
    )

  private def courseLecturerRows(s: Snapshot) = s.courses.flatMap { c =>
    c.lecturers.zipWithIndex.map { (a, i) =>
      (c.id, i, a.lecturerId, a.swsShare, a.order, a.responsible)
    }
  }

  private val insertSessions =
    Update[(String, Int, String, Int, Int, BigDecimal, Option[Int], Option[Int], Option[String])](
      """insert into sessions (id, ord, course_id, group_no, part, sws, day, slot, room_id)
         values (?,?,?,?,?,?,?,?,?)"""
    )

  private def sessionRows(s: Snapshot) = s.sessions.zipWithIndex.map { (x, i) =>
    (
      x.id,
      i,
      x.courseId,
      x.group,
      x.part,
      x.sws,
      x.placement.map(_.day),
      x.placement.map(_.slot),
      x.placement.flatMap(_.roomId)
    )
  }
