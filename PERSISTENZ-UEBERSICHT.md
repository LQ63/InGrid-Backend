# INgrid Backend – Persistenz (ADR-0008): Übersicht & Bedienung

**Stand:** 2026-11-16 · **Branches:** `backend@feat/postgresql-persistence` (2 Commits),
`Docs@feat/adr-0008-postgresql-persistence` (1 Commit) · **nicht gepusht**, keine MRs
· `client` **unverändert** (keine API-Änderung)

**Neu im Stack:** PostgreSQL 17 · doobie 1.0.0-RC12 · Flyway 13.12.2 · HikariCP

---

## 1. Was ist neu – in einem Satz

Der Zustand liegt jetzt in PostgreSQL statt nur im Prozess. Der `Snapshot` bleibt als
**Lesemodell im Speicher**; jede Mutation schreibt in einer Transaktion und veröffentlicht den
neuen Snapshot erst nach dem Commit. Lesezugriffe gehen nie an die Datenbank.

Ohne `INGRID_DB_URL` verhält sich das Backend **exakt wie vorher** (alles im Speicher) – der
Entwicklungsablauf und der Mock-Server des Frontends bleiben unberührt.

### Neue und geänderte Dateien

| Datei | Inhalt |
| :--- | :--- |
| `commons/Store.scala` | **geändert:** Port `SnapshotRepository` + `Scope`, `Snapshot.empty`, `Store` mit Mutex und Write-Through, `Store.persisted` |
| `persistence/Database.scala` | **neu:** Env-Konfiguration, Flyway-Migration, Hikari-Pool, `repository(config)` |
| `persistence/PostgresRepository.scala` | **neu:** `load` (ganzer Zustand, eine Transaktion), `save` (vollständiges Überschreiben, eine Transaktion) |
| `persistence/Rows.scala` | **neu:** Spaltenabbildung der 9 persistierten Enums über ihren `code` |
| `resources/db/migration/V1__schema.sql` | **neu:** 15 Tabellen + Constraints |
| `Main.scala` | **geändert:** `storeFrom(env)` wählt Postgres oder Speicher |
| `architecture/ArchitectureSpec.scala` | **geändert:** 3 neue Regeln (s. Abschnitt 6) |
| `persistence/SnapshotRepositorySpec.scala` | **neu:** 18 Tests (Konfiguration, Round-Trip, Store, Entry Point) |
| `pom.xml` | **geändert:** 5 Dependencies + `dependencyManagement` (s. Abschnitt 7) |
| `docker-compose.yml` | **neu:** lokale Entwicklungsdatenbank |
| `.gitlab-ci.yml` | **geändert:** `postgres`-Service für den `test`-Job |

---

## 2. Datenfluss

```text
Start:   Flyway-Migration → load(Scope.All)
         ├─ Daten vorhanden → Snapshot in den Store
         └─ leer            → demodata-v3.json importieren (einmalig)

Lesen:   Route → store.query(f) → Snapshot im Speicher        (keine DB-Runde)

Mutieren: Route → store.mutate(f)
          └─ Mutex ─ f(snapshot) ─ repo.save(…) ─ ref.set(next)
             ApiError in f  → nichts geschrieben, Zustand unverändert
             Fehler in save → Snapshot wird nicht veröffentlicht
```

Der Store ist damit ein **einzelner Schreiber**. Das hält auch die ID-Vergabe der Routen
(`max(id) + 1` in `CourseRoutes`/`PlanRoutes`) rennfrei.

---

## 3. Schema

15 Tabellen, 1:1 zum Domänenmodell aus `commons/Model.scala`:

```text
terms ─ term_weeks        timeslots        programs
rooms ─ room_equipment    lecturers ─ lecturer_unavailable
cohorts ─ plans
courses ─ course_weeks, course_cohorts, course_lecturers
sessions
```

* **Enums** als `code` der API-Spezifikation (`VORLESUNG`, `HOERSAAL`, …), nie als Scala-Name.
  Ein unbekannter Code lässt den Ladevorgang laut scheitern statt still zu verschlucken.
* **`ord`-Spalte in jeder Tabelle.** Die Domäne arbeitet mit geordneten `List`s; Ausgabereihenfolge
  und Round-Trip-Gleichheit hängen daran.
* **Invarianten aus `Seed.validate` als Constraints:** ein Plan pro Studiengruppe (`unique`),
  höchstens eine verantwortliche Lehrperson (partieller Unique-Index), Platzierung vollständig
  oder leer (`(day is null) = (slot is null)`), Raum nur mit Zeitslot, `parent_id <> id`,
  `ON DELETE CASCADE` für das Löschkonzept.
* **Nicht gespeichert** (bei jedem Lesezugriff berechnet): `capacity`, `placedCount`, `eventCount`,
  `conflictCount`, `planId`, `conflicts[]`, `usedSlots`. Sie sind Funktionen anderer Daten – eine
  zweite Quelle der Wahrheit könnte widersprechen. `conflictCount` hängt sogar an *fremden*
  Plänen, kann also gar nicht sinnvoll fortgeschrieben werden.

---

## 4. Server starten

Voraussetzung: `mvn` 3.9+ im `PATH` (IntelliJ bringt ein eigenes Maven mit; im Terminal ggf. das
Wrapper-Maven unter `~/.m2/wrapper/dists/apache-maven-3.9.9-bin/*/apache-maven-3.9.9/bin`).

### a) Ohne Datenbank – wie bisher

```bash
mvn exec:java
```

Loggt `Keine Datenbank konfiguriert – Demodaten nur im Speicher, Änderungen sind flüchtig`.

### b) Mit PostgreSQL

```bash
docker compose up -d db                       # Postgres 17 auf Host-Port 5433

export INGRID_DB_URL=jdbc:postgresql://localhost:5433/ingrid
export INGRID_DB_USER=ingrid
export INGRID_DB_PASSWORD=ingrid

mvn exec:java
```

Erwartete Logzeilen beim ersten Start `Leere Datenbank – Demodaten importiert`, danach
`Zustand aus der Datenbank geladen`.

```bash
curl http://localhost:8080/api/v1/plans
curl http://localhost:8080/api/v1/courses/e2/sessions
```

### c) Demodaten zurücksetzen

Der Zustand überlebt jetzt den Neustart. Für eine Vorführung:

```bash
INGRID_DB_RESET=true mvn exec:java      # Schema verwerfen, migrieren, neu importieren
```

Alternativ hart: `docker compose down -v && docker compose up -d db`.

### Umgebungsvariablen

| Variable | Default | Zweck |
| :--- | :--- | :--- |
| `INGRID_PORT` | `8080` | HTTP-Port |
| `INGRID_HOST` | `0.0.0.0` | Bind-Adresse |
| `INGRID_DB_URL` | – | JDBC-URL. **Fehlt sie, läuft alles im Speicher.** Muss mit `jdbc:postgresql:` beginnen, sonst Abbruch. |
| `INGRID_DB_USER` | `ingrid` | Datenbank-Benutzer |
| `INGRID_DB_PASSWORD` | – | Passwort |
| `INGRID_DB_RESET` | `false` | `true` verwirft das Schema beim Start. Andere Werte als `true`/`false` → Abbruch. |

Gesetzte, aber ungültige Werte sind immer ein Fehler – genau wie bei `INGRID_PORT`. Ein stiller
Rückfall auf den Default würde die Fehlkonfiguration verstecken.

---

## 5. Tests

```bash
mvn test                      # ohne Datenbank: 183 grün + 11 canceled
```

Mit Datenbank laufen auch die Persistenztests:

```bash
docker compose up -d db
export INGRID_DB_URL=jdbc:postgresql://localhost:5433/ingrid
export INGRID_DB_USER=ingrid INGRID_DB_PASSWORD=ingrid

mvn clean test                # 194 grün, 0 canceled
```

Ohne `INGRID_DB_URL` melden sich die Persistenztests als **canceled**, nicht als grün – eine
fehlende Datenbank kann also nie wie ein erfolgreicher Lauf aussehen.

Einzelne Suite:

```bash
mvn test -Dsuites=ingrid.persistence.SnapshotRepositorySpec
mvn test -Dsuites=ingrid.bdd.CucumberSpec
mvn test -Dsuites=ingrid.architecture.ArchitectureSpec
```

Coverage:

```bash
mvn scoverage:report          # 99,72 % Statement / 99,49 % Branch
                             # Bericht: target/site/scoverage/index.html
```

Verbleibende 3 ungedeckte Statements liegen **außerhalb** dieser Änderung und haben keinen Test:
`Main.run` (liest `sys.env`), in `PlanRoutes` ein unbekannter `source.type` und das Kopieren eines
Plans aus sich selbst.

### Was die Persistenztests prüfen

| Gruppe | Inhalt |
| :--- | :--- |
| Konfiguration (5) | fehlende/ungültige URL, Defaults, `INGRID_DB_RESET`-Parsing – laufen ohne Datenbank |
| In-Memory-Repository (2) | meldet leeren Zustand, speichert nichts |
| PostgreSQL (7) | leere DB → `None`; **Round-Trip** Demodaten, Einplanung, Ausplanung, Löschung, Anlegen; unbekannter Enum-Code scheitert laut |
| Entry Point (1) | `Main.storeFrom` importiert einmalig und findet den Zustand beim zweiten Start wieder |
| Store (3) | Import nur einmal, Mutation überlebt einen neuen Store, fehlgeschlagene Mutation schreibt nichts |

Der zentrale Test ist der **Round-Trip**: `save` → `load` → `== seed`. Weil `Snapshot` eine Case
Class ist, deckt diese eine Zusicherung die komplette Spaltenabbildung inklusive Listenreihenfolge
und `BigDecimal`-Skalierung ab.

### Manuell gegengeprüft (End-to-End)

Termin `e2-g2p1` über `PUT /sessions/e2-g2p1/placement` eingeplant, Zeile in `psql` bestätigt,
Prozess beendet, neuer Prozess gestartet: Platzierung war da, `placedCount` von 5 auf 6 **neu
berechnet**.

---

## 6. Architekturregeln (ArchUnit, neu)

1. `ingrid.persistence` kennt nur die Kompositionswurzel – die Slices sehen den Port, nie den Adapter.
2. `persistence` hängt an keinem Slice und nicht an der Wurzel.
3. **Kein Feld vom Typ `Snapshot` außerhalb von `commons`.** Das ist die Regel, die das Entfernen
   des gehaltenen Snapshots billig hält: solange niemand außer dem Store einen Snapshot über einen
   Request hinaus hält, ist ein eingeschränktes Laden pro Request eine Änderung in *einer* Datei.

---

## 7. Fallstricke (bereits gelöst, aber gut zu wissen)

**Versionen der Effekt-Bibliotheken sind in `dependencyManagement` gepinnt.** doobie und http4s
bringen unterschiedliche Versionen derselben Module mit, und Maven mischt sie stillschweigend:

| Konflikt | Symptom |
| :--- | :--- |
| `cats-effect` 3.7.0 vs. `cats-effect-std` 3.7.1, `fs2-io` 3.12.2 vs. `fs2-core` 3.14.0 | Kompiliert, **hängt dann**: alle Worker-Threads geparkt, die Cucumber-Suite lief 12 Minuten ins Nichts. Gefunden nur über einen Thread-Dump. |
| `slf4j-api` 1.7.36 (aus `doobie-hikari`) gegen Logback 1.6 (slf4j 2.0) | **Logging komplett stumm**, ohne Fehlermeldung. |

Gepinnt sind daher `cats-effect` 3.7.1 (alle drei Module), `fs2` 3.14.0 (beide Module) und
`slf4j-api` 2.0.17. Beim nächsten Upgrade einer der beiden Bibliotheken diese Blöcke mitziehen.

**Weitere Stolpersteine**

* Host-Port **5433** statt 5432: ein lokal installiertes PostgreSQL belegt meist 5432, und unter
  Windows sind Teile des Portbereichs von Hyper-V reserviert (55432 war hier blockiert).
* `Queries.load` ist bewusst ein `def`. Als `val` würde es vor den Abfragen initialisiert, die es
  zusammensetzt, und diese als `null` lesen.
* CI braucht **kein** privilegiertes Docker: der `test`-Job nutzt einen GitLab-`services`-Container,
  nicht Testcontainers.

---

## 8. Bewusste Grenzen

* **Genau eine Backend-Instanz.** Zwei Replicas hätten zwei Lesemodelle, die nichts abgleicht.
  Das Compose-Deployment betreibt einen Container; `replicas` muss bei 1 bleiben.
* **Speicherbedarf wächst mit der Aufbewahrungsfrist** (Löschkonzept: ~10 Semester, gebraucht wird
  nur das aktive). `load` nimmt deshalb von Anfang an einen `Scope`-Parameter.
* **`save` überschreibt den gesamten Zustand.** Bei einigen hundert Zeilen billiger als eine
  Differenzberechnung, die vom Snapshot abweichen kann. Der Port übergibt den vorherigen Snapshot
  bereits mit – eine inkrementelle Variante braucht keine Signaturänderung.
* **Änderungen von außen müssen durch `Store.mutate` laufen**, insbesondere die
  `COURSE_UPDATED`-Ereignisse aus ADR-0006. Sonst driftet das Lesemodell unbemerkt.

---

## 9. Offene Punkte

* **Release-Gate:** Der `feat:`-Commit lässt yeet die Minor-Version des Backends anheben. Laut
  FR-DEP-04 verlangt das Deployment-Gate identische `MAJOR.MINOR` bei Backend und Client – das
  Deployment blockiert also, bis der Client eine passende Minor-Version veröffentlicht, obwohl sich
  der API-Vertrag nicht geändert hat.
* Aufbewahrung umsetzen: `archived_at`, quartalsweiser Purge-Job, Anonymisierung der Lehrpersonen.
* Tabellen für den Indigit-Write-Back (`PENDING_SYNC`/`SYNCED`/`SYNC_FAILED`) und die Retry-Mailbox.
* Datenbank-Backup auf den Fünf-Jahres-Horizont ziehen.
* Optimistische Nebenläufigkeit (ETag / `If-Match`), sobald mehrere Planende gleichzeitig arbeiten.
* Die drei ungedeckten Statements aus Abschnitt 5 schließen.

Begründung aller Entscheidungen inklusive der verworfenen Optionen (MongoDB, Datei-Persistenz,
Repository pro Slice): `Docs/docs/adr/0008-postgresql-persistence.md`.
