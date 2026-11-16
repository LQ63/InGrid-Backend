-- INgrid persistence schema (ADR-0008).
--
-- The tables mirror the domain model of `ingrid.commons.Model` one to one. Derived values
-- (capacity, placedCount, eventCount, conflictCount, planId) are NOT stored - they are computed
-- on every read, see `ingrid.scheduling.Projections`.
--
-- Every table carries an `ord` column: the domain works with ordered `List`s, and both the API
-- output order and the round-trip test depend on it being preserved. Enum values are stored as
-- the `code` string of the API specification, never as the Scala case name.
--
-- The constraints repeat the invariants that `ingrid.commons.Seed.validate` checks on import, so
-- that the database stays authoritative even if data ever arrives through another path.

-- ---------------------------------------------------------------- Master data

create table terms (
    id         text    primary key,
    ord        integer not null,
    kind       text    not null,
    start_year integer not null,
    start_date text    not null,
    end_date   text    not null,
    label      text    not null
);

create table term_weeks (
    term_id       text    not null references terms (id) on delete cascade,
    ord           integer not null,
    week          integer not null check (week >= 1),
    calendar_week integer not null,
    start_date    text    not null,
    end_date      text    not null,
    primary key (term_id, week)
);

create table timeslots (
    slot       integer primary key check (slot between 0 and 5),
    ord        integer not null,
    start_time text    not null,
    end_time   text    not null
);

create table programs (
    id           text    primary key,
    ord          integer not null,
    name         text    not null,
    abbreviation text    not null
);

create table rooms (
    id         text    primary key,
    ord        integer not null,
    name       text    not null,
    building   text    not null,
    kind       text    not null,
    managed    boolean not null,
    department text
);

-- A room without SITZPLAETZE would silently have capacity 0; the invariant is checked on import
-- (Seed.validate) and cannot be expressed as a row constraint, hence only the value-kind rule here.
create table room_equipment (
    room_id    text    not null references rooms (id) on delete cascade,
    ord        integer not null,
    kind       text    not null,
    item_count integer check (item_count >= 0),
    primary key (room_id, ord)
);

create table lecturers (
    id              text    primary key,
    ord             integer not null,
    first_name      text,
    last_name       text    not null,
    title           text,
    academic_degree text,
    department      text,
    status          text    not null
);

create table lecturer_unavailable (
    lecturer_id text    not null references lecturers (id) on delete cascade,
    ord         integer not null,
    day         integer not null check (day between 0 and 4),
    slot        integer not null check (slot between 0 and 5),
    start_date  text,
    end_date    text,
    reason      text,
    primary key (lecturer_id, ord)
);

-- ---------------------------------------------------------------- Planning data

create table cohorts (
    id         text    primary key,
    ord        integer not null,
    program_id text    not null references programs (id),
    semester   integer not null check (semester >= 1),
    term_id    text    not null references terms (id),
    students   integer check (students >= 0)
);

-- A cohort has at most one plan (Snapshot.planByCohortId relies on it).
create table plans (
    id         text    primary key,
    ord        integer not null,
    cohort_id  text    not null unique references cohorts (id) on delete cascade,
    term_id    text    not null references terms (id),
    status     text    not null,
    updated_at text    not null
);

create table courses (
    id                    text         primary key,
    ord                   integer      not null,
    number                text,
    title                 text         not null,
    abbreviation          text,
    course_type           text         not null,
    sws                   numeric(4, 1) not null check (sws > 0),
    group_count           integer      not null check (group_count >= 1),
    kind                  text         not null,
    expected_participants integer check (expected_participants >= 0),
    max_participants      integer check (max_participants >= 0),
    language              text         not null,
    -- Deferred: a full rewrite inserts the courses in list order, so a child can precede its
    -- lecture. The reference is checked at commit time instead of per row.
    parent_id             text references courses (id) on delete cascade
                               deferrable initially deferred,
    constraint courses_parent_not_self check (parent_id is null or parent_id <> id)
);

-- Empty week list means "all weeks of the term" - the absence of rows carries that meaning.
create table course_weeks (
    course_id text    not null references courses (id) on delete cascade,
    ord       integer not null,
    week      integer not null check (week >= 1),
    primary key (course_id, week)
);

create table course_cohorts (
    course_id text    not null references courses (id) on delete cascade,
    ord       integer not null,
    cohort_id text    not null references cohorts (id) on delete cascade,
    primary key (course_id, cohort_id)
);

create table course_lecturers (
    course_id        text    not null references courses (id) on delete cascade,
    ord              integer not null,
    lecturer_id      text    not null references lecturers (id),
    sws_share        numeric(4, 1) check (sws_share > 0),
    assignment_order integer not null,
    responsible      boolean not null,
    primary key (course_id, ord)
);

-- At most one responsible lecturer per course (Seed.validate expects exactly one when the list
-- is non-empty; "exactly" cannot be a row constraint, "at most" can).
create unique index course_lecturers_single_responsible
    on course_lecturers (course_id)
    where responsible;

-- `day`/`slot` null means unscheduled; a room without a time slot is impossible, a time slot
-- without a room is the NO_ROOM case.
create table sessions (
    id         text    primary key,
    ord        integer not null,
    course_id  text    not null references courses (id) on delete cascade,
    group_no   integer not null check (group_no >= 1),
    part       integer not null check (part >= 1),
    sws        numeric(4, 1) not null check (sws > 0),
    day        integer check (day between 0 and 4),
    slot       integer check (slot between 0 and 5),
    room_id    text references rooms (id),
    unique (course_id, group_no, part),
    constraint sessions_placement_complete check ((day is null) = (slot is null)),
    constraint sessions_room_needs_slot check (room_id is null or day is not null)
);

create index sessions_course_id_idx on sessions (course_id);
create index sessions_placement_idx on sessions (day, slot) where day is not null;
