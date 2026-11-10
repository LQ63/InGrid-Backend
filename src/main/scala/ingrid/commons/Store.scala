package ingrid.commons

import cats.effect.{IO, Ref}

/** Complete state of the prototype.
  *
  * Master data (terms, weeks, time grid, study programs, rooms, lecturers) is immutable;
  * `cohorts`, `plans`, `courses` and `sessions` are mutable.
  *
  * The indexes are `lazy` so that a snapshot stays cheap to copy - after a change only what is
  * actually read gets re-indexed.
  */
final case class Snapshot(
    terms: List[Term],
    weeks: Map[String, List[Week]],
    timeslots: List[Timeslot],
    programs: List[Program],
    rooms: List[Room],
    lecturers: List[Lecturer],
    cohorts: List[Cohort],
    plans: List[Plan],
    courses: List[Course],
    sessions: List[Session]
):
  lazy val termById: Map[String, Term]         = terms.map(t => t.id -> t).toMap
  lazy val programById: Map[String, Program]   = programs.map(p => p.id -> p).toMap
  lazy val roomById: Map[String, Room]         = rooms.map(r => r.id -> r).toMap
  lazy val lecturerById: Map[String, Lecturer] = lecturers.map(l => l.id -> l).toMap
  lazy val cohortById: Map[String, Cohort]     = cohorts.map(c => c.id -> c).toMap
  lazy val planById: Map[String, Plan]         = plans.map(p => p.id -> p).toMap
  lazy val courseById: Map[String, Course]     = courses.map(c => c.id -> c).toMap
  lazy val sessionById: Map[String, Session]   = sessions.map(s => s.id -> s).toMap

  /** A cohort has at most one plan. */
  lazy val planByCohortId: Map[String, Plan] = plans.map(p => p.cohortId -> p).toMap

  /** A course can be attended by several cohorts. */
  lazy val coursesByCohortId: Map[String, List[Course]] =
    courses.flatMap(c => c.cohortIds.map(_ -> c)).groupMap(_._1)(_._2)

  lazy val sessionsByCourseId: Map[String, List[Session]] = sessions.groupBy(_.courseId)

  /** Children (exercises, labs) per lecture. */
  lazy val childrenByParentId: Map[String, List[Course]] =
    courses.flatMap(c => c.parentId.map(_ -> c)).groupMap(_._1)(_._2)

  lazy val placedSessions: List[Session] = sessions.filter(_.placed)

  def sessionsFor(courseId: String): List[Session] =
    sessionsByCourseId.getOrElse(courseId, Nil).sortBy(s => (s.group, s.part))

  def childrenOf(courseId: String): List[Course] =
    childrenByParentId.getOrElse(courseId, Nil).sortBy(_.id)

  def coursesOf(cohortId: String): List[Course] =
    coursesByCohortId.getOrElse(cohortId, Nil)

  def courseOf(session: Session): Option[Course] = courseById.get(session.courseId)

  /** Term of a course - via its cohorts. */
  def termOf(course: Course): Option[String] =
    course.cohortIds.flatMap(cohortById.get).map(_.termId).headOption

  def termOf(session: Session): Option[String] = courseOf(session).flatMap(termOf)

  def weeksOf(termId: String): List[Week] = weeks.getOrElse(termId, Nil)

  def timeslot(slot: Int): Option[Timeslot] = timeslots.find(_.slot == slot)

  /** Weeks of a course; empty means "all weeks of the term". */
  def effectiveWeeks(course: Course): List[Int] =
    if course.weeks.nonEmpty then course.weeks
    else termOf(course).map(weeksOf(_).map(_.week)).getOrElse(Nil)

  def requireTerm(id: String): Term =
    termById.getOrElse(id, throw ApiError.notFound(s"Semester $id nicht gefunden"))
  def requireProgram(id: String): Program =
    programById.getOrElse(id, throw ApiError.notFound(s"Studiengang $id nicht gefunden"))
  def requireRoom(id: String): Room =
    roomById.getOrElse(id, throw ApiError.notFound(s"Raum $id nicht gefunden"))
  def requireLecturer(id: String): Lecturer =
    lecturerById.getOrElse(id, throw ApiError.notFound(s"Lehrperson $id nicht gefunden"))
  def requireCohort(id: String): Cohort =
    cohortById.getOrElse(id, throw ApiError.notFound(s"Kohorte $id nicht gefunden"))
  def requirePlan(id: String): Plan =
    planById.getOrElse(id, throw ApiError.notFound(s"Plan $id nicht gefunden"))
  def requireCourse(id: String): Course =
    courseById.getOrElse(id, throw ApiError.notFound(s"Veranstaltung $id nicht gefunden"))
  def requireSession(id: String): Session =
    sessionById.getOrElse(id, throw ApiError.notFound(s"Termin $id nicht gefunden"))

  def withCohorts(cs: List[Cohort]): Snapshot = copy(cohorts = cs)
  def withPlans(ps: List[Plan]): Snapshot     = copy(plans = ps)
  def withCourses(cs: List[Course]): Snapshot = copy(courses = cs)
  def withSessions(ss: List[Session]): Snapshot = copy(sessions = ss)

  def replaceSession(s: Session): Snapshot =
    withSessions(sessions.map(x => if x.id == s.id then s else x))

  def replaceCourse(c: Course): Snapshot =
    withCourses(courses.map(x => if x.id == c.id then c else x))

object Snapshot:
  def from(data: SeedData): Snapshot =
    Snapshot(
      terms = data.terms,
      weeks = data.weeks,
      timeslots = data.timeslots,
      programs = data.programs,
      rooms = data.rooms,
      lecturers = data.lecturers,
      cohorts = data.cohorts,
      plans = data.plans,
      courses = data.courses,
      sessions = data.sessions
    )

/** Thread-safe in-memory store.
  *
  * The database decision is still open (cf. architecture docs) - the store encapsulates access so
  * that persistence can be put behind it later.
  */
final class Store(ref: Ref[IO, Snapshot]):

  def read: IO[Snapshot] = ref.get

  /** Read access that may throw domain errors as `ApiError`. */
  def query[A](f: Snapshot => A): IO[A] = ref.get.flatMap(s => IO(f(s)))

  /** Atomic read-modify-write. If `f` throws an `ApiError`, the state stays unchanged. */
  def mutate[A](f: Snapshot => (Snapshot, A)): IO[A] =
    ref
      .modify { s =>
        try
          val (next, a) = f(s)
          (next, IO.pure(a))
        catch case e: ApiError => (s, IO.raiseError[A](e))
      }
      .flatten

object Store:
  def seeded: IO[Store] =
    Seed.load.map(Snapshot.from).flatMap(Ref.of[IO, Snapshot]).map(new Store(_))

  def of(snapshot: Snapshot): IO[Store] = Ref.of[IO, Snapshot](snapshot).map(new Store(_))
