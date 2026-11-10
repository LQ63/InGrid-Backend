Feature: Domain model rules
  As a developer
  I want the rules of the domain model to be documented as executable examples
  so that the derived values and the demo data invariants stay trustworthy.

  Background:
    Given the demo data is loaded

  Scenario Outline: One slot equals 2 SWS, so odd SWS are rounded up to whole slots (FR-SCH-04)
    Then a course with "<sws>" SWS has <sessions> sessions per group and books "<booked>" SWS

    Examples:
      | sws | sessions | booked |
      | 0   | 0        | 0      |
      | 1   | 1        | 2      |
      | 2   | 1        | 2      |
      | 3   | 2        | 4      |
      | 4   | 2        | 4      |
      | 5   | 3        | 6      |

  Scenario: The responsible lecturer of a course is the one marked as responsible
    Then the responsible lecturer of course "e1" is "becker"

  Scenario: Without a responsibility flag the first lecturer by order is responsible
    Given nobody is marked as responsible for course "e1"
    Then the responsible lecturer of course "e1" is "becker"

  Scenario: A course without lecturers has no responsible lecturer
    Given the state also contains a course with the id "LSF-4711" for cohort "inf1"
    Then course "LSF-4711" has no responsible lecturer

  Scenario: Placements and unavailable times refer to a position in the weekly grid
    Then session "e1-g1p1" is placed on day 0 in slot 1
    And lecturer "wolf" is unavailable on day 3 in slot 2

  Scenario Outline: Inconsistent demo data is rejected at startup
    When the demo data is changed so that "<defect>"
    Then the validation reports "<message>"
    And the checked demo data is rejected with "<message>"

    Examples:
      | defect                                       | message                                             |
      | the weeks of ws2026 start at 2               | weeks['ws2026']: Wochennummern sind nicht 1..15     |
      | the seats of room c-0.01 have no count       | Room 'c-0.01': SITZPLAETZE ohne count               |
      | the workstations of room b-0.08 have no count | Room 'b-0.08': WORKSTATION erwartet eine Anzahl    |

  Scenario Outline: Enum values are exchanged via their API code
    Then the <enum> code "<code>" survives a JSON round trip
    And the <enum> code "UNKNOWN_VALUE" is rejected

    Examples:
      | enum                   | code                   |
      | CoursePlacementStatus  | placed                 |
      | CoursePlacementStatus  | open                   |
      | CoursePlacementStatus  | conflict               |
      | RoomAvailabilityStatus | free                   |
      | RoomAvailabilityStatus | occupied               |
      | RoomAvailabilityStatus | too_small              |
      | RoomAvailabilityStatus | unsuitable             |
      | ConflictCode           | LECTURER_UNAVAILABLE   |
      | ConflictCode           | LECTURER_DOUBLE_BOOKED |
      | ConflictCode           | COHORT_OVERLAP         |
      | ConflictCode           | ROOM_DOUBLE_BOOKED     |
      | ConflictCode           | ROOM_TOO_SMALL         |
      | ConflictCode           | ROOM_UNSUITABLE        |
      | ConflictCode           | NO_ROOM                |
