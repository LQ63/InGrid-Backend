# INgrid Backend – Raumplanung (Prototyp)

Backend zum Raumplanungs-Prototypen der Fakultät Informatik, HTWG Konstanz.
Implementiert die 24 Endpunkte aus [`docs/message.txt`](docs/message.txt) bzw.
[`docs/raumplanung-api-paket/raumplanung-api.yaml`](docs/raumplanung-api-paket/raumplanung-api.yaml).

- Basis-URL: `http://localhost:8080/api/v1`, JSON
- Zeitraster: `day` = 0–4 (Mo–Fr), `slot` = 0–5 (08:00–09:30 … 17:30–19:00)

---

## Tech-Stack

| Komponente | Technologie |
| :--- | :--- |
| Sprache | Scala **3.9.0** (aktuelle LTS-Linie) |
| HTTP | http4s **0.23.38** (Ember-Server, funktionaler Stil auf Cats Effect) |
| JSON | circe **0.14.17** |
| Persistenz | PostgreSQL via doobie **1.0.0-RC12**, Migrationen mit Flyway **13.12.2** (ADR-0008) |
| Logging | Logback **1.6.6** |
| Build | Maven **3.9+** |

Begründung des funktionalen Stils und der Modulstruktur: siehe
[ADR-0002](docs/ingrid-docs/docs/adr/0002-vertical-slice-architecture.md).

---

## Starten

```bash
mvn exec:java
```

Danach z. B.:

```bash
curl http://localhost:8080/api/v1/stats?termId=ws2026
curl http://localhost:8080/api/v1/plans/p1/events
```

Konfiguration über Umgebungsvariablen (optional):

| Variable | Default | Zweck |
| :--- | :--- | :--- |
| `INGRID_PORT` | `8080` | HTTP-Port |
| `INGRID_HOST` | `0.0.0.0` | Bind-Adresse |
| `INGRID_DB_URL` | – | JDBC-URL der PostgreSQL-Datenbank. Ohne diese Variable läuft der Zustand nur im Speicher. |
| `INGRID_DB_USER` | `ingrid` | Datenbank-Benutzer |
| `INGRID_DB_PASSWORD` | – | Datenbank-Passwort |
| `INGRID_DB_RESET` | `false` | Mit `true` wird das Schema beim Start verworfen und neu angelegt – so kommen die Demodaten für eine Vorführung zurück. |

CORS ist für alle Origins offen, damit das Angular-Frontend von einem anderen Port zugreifen kann.

### Nutzung in IntelliJ

IntelliJ bringt ein eigenes Maven mit – eine separate Maven-Installation ist für die IDE nicht
nötig (`Settings → Build, Execution, Deployment → Build Tools → Maven` → *Maven home:* `Bundled`).
Für das Terminal brauchst du Maven 3.9+ im `PATH`.

1. `File → Settings → Plugins → Marketplace` → „Scala“ installieren, IntelliJ neu starten.
2. `File → Open` → direkt die Datei `pom.xml` auswählen (nicht den Ordner) → Import als
   Maven-Projekt.
3. `View → Tool Windows → Maven` → dort die Lifecycle-Ziele `clean`, `test`, `package`.

Den Server startest du über eine eigene Run Configuration (`Run → Edit Configurations → + → Maven`)
mit *Command line* `exec:java`. Alternativ eine *Application*-Konfiguration mit Main class
`ingrid.Main` – die startet schneller, weil Maven nicht dazwischenhängt.

Einzelne Tests laufen per Rechtsklick auf eine `*Spec.scala` → *Run*.

#### JDK-Wahl

Scala 3.9 LTS unterstützt laut
[JDK-Kompatibilitätstabelle](https://docs.scala-lang.org/overviews/jdk-compatibility/overview.html)
JDK 8 bis 26; empfohlen sind die LTS-Versionen 17, 21 oder 25. Hier erprobt ist JDK 22, das
Bytecode-Target steht über `maven.compiler.release` auf 21. Das JDK muss an drei Stellen konsistent
gesetzt sein:

* `Settings → Build, Execution, Deployment → Build Tools → Maven → Runner` → *JRE*
* `Settings → Build, Execution, Deployment → Compiler → Scala Compiler → Scala Compile Server` → *JDK*
* `File → Project Structure → Project` → *Project SDK*

---

## Datenhaltung

Quelle der Wahrheit ist **PostgreSQL** (ADR-0008). Der komplette Zustand wird beim Start in einen
`Snapshot` geladen und im Speicher gehalten; Lesezugriffe gehen nie an die Datenbank, jede
Mutation schreibt in einer Transaktion und veröffentlicht den neuen Snapshot erst nach dem
Commit (`commons/Store.scala`). Der Store ist damit ein einzelner Schreiber – das hält auch die
ID-Vergabe der Routen (`max(id) + 1`) rennfrei.

Grund für den gehaltenen Snapshot: die Planungsregeln (`ConflictRules`, `Projections`) sind reine
Funktionen über den **gesamten** Zustand – eine Drag-Vorschau prüft 30 Tag/Slot-Kombinationen in
einem Request. Die Zwischenschicht bleibt austauschbar, solange niemand außer dem Store einen
Snapshot über einen Request hinaus hält; ein ArchUnit-Test sichert das ab.

Ist `INGRID_DB_URL` **nicht** gesetzt, läuft alles wie bisher nur im Speicher – das ist der Modus
für `mvn exec:java` und den Mock-Server des Frontends. Änderungen gelten dann bis zum Neustart.

Eine leere Datenbank wird beim ersten Start einmalig aus
[`src/main/resources/seed/demodata-v3.json`](src/main/resources/seed/demodata-v3.json) gefüllt;
danach überlebt der Zustand den Neustart. Das Schema liegt in
[`src/main/resources/db/migration`](src/main/resources/db/migration) und wird beim Start von
Flyway angewendet.

Lokale Datenbank:

```bash
docker compose up -d db
export INGRID_DB_URL=jdbc:postgresql://localhost:5433/ingrid
export INGRID_DB_USER=ingrid INGRID_DB_PASSWORD=ingrid
mvn exec:java
```

Die PostgreSQL-Tests laufen nur mit gesetztem `INGRID_DB_URL`; ohne Datenbank melden sie sich als
*canceled*, nicht als grün.

**Abgeleitete Felder werden nie gespeichert, sondern bei jedem Lesezugriff berechnet:**
`conflicts[]`, `usedSlots`, `placedCount`, `eventCount`, `conflictCount`, `eventCount` der
Dozierenden und `planId` der Semester. Die vorberechneten Werte aus den Demodaten werden beim
Einlesen verworfen – die berechneten Werte reproduzieren sie exakt.

---

## Modulstruktur (Vertical Slices, ADR-0002)

```text
src/main/scala/ingrid/
├── Main.scala                 # Serverstart, Routing-Komposition, CORS
├── commons/                   # Stammdaten & Basistypen, keine Geschäftslogik
│   ├── Model.scala            #   Entitäten, Enums, Zeitraster (Grid)
│   ├── Dto.scala              #   slice-übergreifende Wire-DTOs (Refs, Conflict, Schedule)
│   ├── Json.scala             #   Codecs der Basistypen
│   ├── Store.scala            #   Snapshot, Store und Persistenz-Port (SnapshotRepository)
│   ├── Seed.scala             #   Laden der Demodaten (API-Form -> Domänenform)
│   ├── Search.scala           #   Freitextsuche für `q`
│   ├── Clock.scala            #   Zeitstempel für `updatedAt`
│   └── ApiError.scala         #   fachlicher Fehler mit HTTP-Status
├── persistence/               # Adapter hinter dem Port; nur Main kennt ihn (ADR-0008)
│   ├── Database.scala         #   Konfiguration, Flyway-Migration, Connection-Pool
│   ├── PostgresRepository.scala #  Laden und Schreiben des Snapshots
│   └── Rows.scala             #   Spaltenabbildung der Enums
├── http/                      # Web-Querschnitt
│   ├── Params.scala           #   Query-Parameter-Decoder
│   └── Responses.scala        #   Fehler -> JSON (`Error`-Schema)
├── scheduling/                # Slice „Einplanung“ – Kern der Domäne
│   ├── ConflictRules.scala    #   reine Regeln: Eignung, Raumwahl, Konflikte
│   ├── Projections.scala      #   Domänenzustand -> DTOs, abgeleitete Zähler
│   ├── SchedulingService.scala#   einplanen / ausplanen / Vorschau
│   ├── SchedulingDto.scala
│   └── SchedulingRoutes.scala
├── masterdata/                # Slice „Stammdaten“: /terms /timeslots /programs /stats
├── rooms/                     # Slice „Räume“
├── lecturers/                 # Slice „Dozierende“
├── cohorts/                   # Slice „Semester“
├── plans/                     # Slice „Pläne“
└── events/                    # Slice „Veranstaltungen“
```

`ConflictRules` und `Projections` sind die öffentliche, seiteneffektfreie Schnittstelle des
Scheduling-Slices; die übrigen Slices greifen ausschliesslich hierüber auf die Planungslogik zu.
`commons` kennt keinen Slice.

---

## Fachliche Regeln

### Konflikte sind Soft Constraints

Konflikte verhindern das Speichern **nie** – sie werden nur in `conflicts[]` gemeldet
(vgl. [Konfliktmanagement](docs/ingrid-docs/docs/specification/conflicts-and-validation.md)).
Eine Veranstaltung gilt als „mit Konflikt“, sobald `conflicts[]` nicht leer ist.

| Code | Auslöser |
| :--- | :--- |
| `LECTURER_UNAVAILABLE` | `(day, slot)` liegt in `unavailable[]` der Dozentin / des Dozenten |
| `LECTURER_DOUBLE_BOOKED` | gleiche Person hält zeitgleich eine andere Veranstaltung |
| `COHORT_OVERLAP` | andere Veranstaltung desselben Semesters zur selben Zeit |
| `ROOM_DOUBLE_BOOKED` | Raum zur selben Zeit anderweitig belegt |
| `ROOM_TOO_SMALL` | `capacity < expectedParticipants` |
| `NO_ROOM` | eingeplant, aber kein passender Raum frei (`placement.roomId = null`) |

Die Reihenfolge in `conflicts[]` folgt dieser Tabelle. Kollisionen werden nur innerhalb
desselben Semesterzeitraums (`termId`) geprüft.

### Raumvergabe

`PUT /events/{id}/placement` ohne `roomId`:

1. Ein bereits zugewiesener Raum bleibt erhalten, solange er weiterhin passt (frei, geeignet,
   gross genug).
2. Sonst der Raum mit der **kleinsten ausreichenden Kapazität** (`capacity >= expectedParticipants`),
   der frei und für den Veranstaltungstyp geeignet ist.
3. Gibt es keinen, wird trotzdem eingeplant – mit `roomId: null` und `NO_ROOM`.

Mit `roomId` wird der gewählte Raum übernommen, auch wenn er Konflikte erzeugt.

**Eignung:** `lab`-Veranstaltungen nur in `lab` oder `pc_pool`; alle anderen nicht in `lab`.

**`GET /rooms/available`** liefert alle Räume mit Status, Priorität bei mehreren Gründen:
`occupied` > `too_small` > `unsuitable`.

---

## Getroffene Annahmen

Punkte, die die Spezifikation offen lässt:

1. **`stats.plansInProgress`** zählt alle Pläne des Zeitraums (auch `pending_approval`) – nur so
   ergibt sich der Wert `3` aus den Demodaten.
2. **`POST /plans` mit `copyFromCatalog: true`**: Hat das Semester schon Veranstaltungen, sind das
   die zu übernehmenden, es wird nichts kopiert. Ist es neu und leer, dient dasselbe Fachsemester
   desselben Studiengangs aus einem anderen Zeitraum als Schablone (Vorjahres-Rollover, vgl.
   [`semester_rollover.feature`](docs/ingrid-docs/docs/specification/features/semester_rollover.feature));
   Titel, Typ, Dozent:in, Teilnehmerzahl und die Platzierung als Ausgangsbasis werden übernommen.
3. **Ein Semester hat höchstens einen Plan** – ein zweiter `POST /plans` auf dasselbe Semester
   endet mit `409`.
4. **Nachrichtentexte** der Konflikte folgen dem Wortlaut der Demodaten. Für
   `ROOM_DOUBLE_BOOKED` und `NO_ROOM` enthalten die Demodaten keine Beispiele; die Texte sind im
   gleichen Stil ergänzt.
5. **IDs** neuer Objekte folgen dem Schema der Demodaten: Semester `programId + semester`
   (z. B. `ds3`), Pläne `p<n>`, Veranstaltungen `e<n>`.
6. **`GET /cohorts/{id}/schedule`** ignoriert `termId` – das Semester bestimmt den Zeitraum bereits.

---

## Tests & Qualitätssicherung

```bash
mvn test              # 213 Tests
mvn scoverage:report  # Abdeckung messen
```

Bericht danach unter `target/site/scoverage/index.html`.

**Stand:** 213 Tests, alle grün. **Statement-Coverage 99,67 %, Branch-Coverage 100 %.**

Nicht abgedeckt sind ausschliesslich die drei Statements in `Main.run` – der `IOApp`-Einstiegspunkt,
der die echte Prozessumgebung liest. Er liesse sich nur über einen eigenen Subprozess abdecken; der
eigentliche Start ist stattdessen über `Main.serveForever` auf einem freien Port getestet.

### Aufbau der Testsuite

| Spec | Prüft |
| :--- | :--- |
| `ConflictRulesSpec` | alle 6 Konfliktcodes inkl. Meldungstexte, Raumeignung, Raumwahl, Semester-Abgrenzung |
| `ProjectionsSpec` | alle abgeleiteten Zähler gegen die vorberechneten Werte der Demodaten |
| `CommonsSpec` | Demodaten-Mapping, Snapshot-Indizes, Store-Atomarität und Rollback, 50 parallele Änderungen |
| `ApiContractSpec` | **Vertragstest**: alle 26 Veranstaltungen und alle 6 Beispielantworten aus `raumplanung-mockdata.json` |
| `BootstrapSpec` | echter Serverstart über HTTP, CORS-Header, Konfiguration, Fehler beim Laden der Demodaten |
| `*RoutesSpec` | je Slice: Filter, Suche, Statuscodes, Validierung, Fortschreiben der Zähler |
| `ErrorHandlingSpec` | JSON-Fehler bei unbekannten Pfaden, falschen Methoden und defekten Bodies |

Der `ApiContractSpec` ist der wichtigste Test: da das Backend `conflicts[]`, `usedSlots`,
`placedCount` und `conflictCount` zur Laufzeit berechnet, während die Demodaten sie von Hand
pflegen, ist die Übereinstimmung ein unabhängiger Nachweis der Planungslogik.

**Noch offen** (gemäss [ADR-0003](docs/ingrid-docs/docs/adr/0003-backend-testing-and-quality-tooling.md)
und [ADR-0005](docs/ingrid-docs/docs/adr/0005-archunit-architecture-testing.md)):
Cucumber-Anbindung der vorhandenen `.feature`-Dateien, Stryker4s, Scalafix und ArchUnit-Regeln.
`.scalafmt.conf` und `scoverage-maven-plugin` liegen vor.

Für **Scalafix** gibt es unter Maven kein für Scala 3 brauchbares Plugin (`scalafix-maven-plugin`
hängt auf Scalafix 0.9.23, Scala-2-Ära). Die in ADR-0003 beschlossene Linting-Stufe ist mit diesem
Build daher nicht umsetzbar; aktuell deckt das Compiler-Flag `-Wunused:all` einen Teil davon ab.

Die `.feature`-Dateien beschreiben eine umfangreichere Domäne als diese Prototyp-API
(Checklisten, Modulvertretung, Forschungssemester, Blockveranstaltungen). Ihre Anbindung setzt
voraus, dass entschieden wird, welche dieser Fachlichkeit das Backend abbilden soll.
