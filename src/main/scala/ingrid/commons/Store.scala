package ingrid.commons

import cats.effect.{IO, Ref}
import cats.effect.std.Mutex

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
  val empty: Snapshot =
    Snapshot(Nil, Map.empty, Nil, Nil, Nil, Nil, Nil, Nil, Nil, Nil)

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

/** How much of the state a load covers (ADR-0008).
  *
  * Only `All` exists today. The parameter is there so that loading a single term - once the
  * retention period keeps ten semesters around - stays a `WHERE` clause instead of a redesign.
  */
enum Scope:
  case All

/** Persistence port: the whole state in, the whole state out.
  *
  * Deliberately free of any driver type so that `commons` keeps its one-way dependencies
  * (ADR-0002). The implementation lives in `ingrid.persistence` and is wired in `Main`.
  */
trait SnapshotRepository:

  /** `None` means "nothing stored yet" - the caller then imports the demo data. */
  def load(scope: Scope): IO[Option[Snapshot]]

  /** Writes `next` durably. `previous` is unused by the full-overwrite implementation and is
    * passed so that a later diffing implementation needs no signature change.
    */
  def save(previous: Snapshot, next: Snapshot): IO[Unit]

object SnapshotRepository:
  /** Keeps the state in the process only - used by the test suite and by `mvn exec:java`
    * without a configured database.
    */
  val inMemory: SnapshotRepository = new SnapshotRepository:
    def load(scope: Scope): IO[Option[Snapshot]]           = IO.none
    def save(previous: Snapshot, next: Snapshot): IO[Unit] = IO.unit

/** Thread-safe store over the current [[Snapshot]], backed by a [[SnapshotRepository]].
  *
  * Reads are served from memory; every write goes to the repository first and is only published
  * afterwards. The mutex makes the store a single writer, which is also what keeps the
  * `max(id) + 1` ID scheme of the routes race-free.
  */
final class Store(ref: Ref[IO, Snapshot], lock: Mutex[IO], repo: SnapshotRepository):

  def read: IO[Snapshot] = ref.get

  /** Read access that may throw domain errors as `ApiError`. */
  def query[A](f: Snapshot => A): IO[A] = ref.get.flatMap(s => IO(f(s)))

  /** Atomic read-modify-write.
    *
    * If `f` throws an `ApiError` nothing is written and the state stays unchanged; the same holds
    * if persisting fails, because the new snapshot is published only after a successful `save`.
    */
  def mutate[A](f: Snapshot => (Snapshot, A)): IO[A] =
    lock.lock.surround {
      for
        current   <- ref.get
        (next, a) <- IO(f(current))
        _         <- repo.save(current, next)
        _         <- ref.set(next)
      yield a
    }

object Store:

  /** Demo data in memory, without persistence. */
  def seeded: IO[Store] = Seed.load.map(Snapshot.from).flatMap(of)

  def of(snapshot: Snapshot): IO[Store] = make(snapshot, SnapshotRepository.inMemory)

  def make(snapshot: Snapshot, repo: SnapshotRepository): IO[Store] =
    for
      ref  <- Ref.of[IO, Snapshot](snapshot)
      lock <- Mutex[IO]
    yield new Store(ref, lock, repo)

  /** The persisted state, or the demo data imported once into an empty database. */
  def persisted(repo: SnapshotRepository): IO[(Store, Boolean)] =
    repo.load(Scope.All).flatMap {
      case Some(stored) => make(stored, repo).map(_ -> false)
      case None =>
        for
          seeded <- Seed.load.map(Snapshot.from)
          _      <- repo.save(Snapshot.empty, seeded)
          store  <- make(seeded, repo)
        yield store -> true
    }
