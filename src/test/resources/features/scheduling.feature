Feature: Scheduling sessions with soft constraints
  As an academic planner
  I want to drop sessions into the weekly grid and get a room suggested
  so that conflicts are reported to me but never block my planning decision.

  Background:
    Given the demo data is loaded

  Scenario: Without a room the server chooses the smallest sufficient free room
    # Software Engineering needs 140 seats: A 1.02 (150) wins over A 1.01 (250) and C 0.01 (400).
    When I put "/sessions/e5-g1p1/placement" with:
      """
      {"day": 0, "slot": 0}
      """
    Then the response status is 200
    And the field "placement.room.id" is "a-1.02"
    And there are no conflicts

  Scenario: An already assigned room is kept while it still fits
    When I put "/sessions/e5-g1p1/placement" with:
      """
      {"day": 4, "slot": 4, "roomId": "a-1.01"}
      """
    And I put "/sessions/e5-g1p1/placement" with:
      """
      {"day": 4, "slot": 5}
      """
    Then the field "placement.room.id" is "a-1.01"

  Scenario: An unsuitable and too small room is reported but accepted (soft constraint)
    When I put "/sessions/e5-g1p1/placement" with:
      """
      {"day": 4, "slot": 4, "roomId": "b-1.20"}
      """
    Then the response status is 200
    And the field "placement.room.id" is "b-1.20"
    And the conflicts contain "ROOM_TOO_SMALL"
    And the conflicts contain "ROOM_UNSUITABLE"
    And the conflict "ROOM_TOO_SMALL" says "Raum B 1.20 zu klein (20 Plätze, 140 TN)"

  Scenario: A room that is not meant for teaching is never chosen automatically
    Given an additional room "x-0.01" of type "BESPRECHUNGSZIMMER" with 200 seats
    When I put "/sessions/e5-g1p1/placement" with:
      """
      {"day": 4, "slot": 4, "roomId": "x-0.01"}
      """
    Then the conflict "ROOM_UNSUITABLE" says "Raum x-0.01 (BESPRECHUNGSZIMMER) ist für VORLESUNG nicht geeignet"
    When I put "/sessions/e5-g1p1/placement" with:
      """
      {"day": 4, "slot": 5}
      """
    Then the field "placement.room.id" is "a-1.02"

  Scenario: A date-limited unavailability applies in the weeks it overlaps
    # Vogt is on a business trip from 2026-11-16 to 2026-11-20 (lecture week 7) on Monday 08:00.
    When I put "/sessions/e4-g1p1/placement" with:
      """
      {"day": 0, "slot": 0}
      """
    Then the conflicts contain "LECTURER_UNAVAILABLE"
    And the conflict "LECTURER_UNAVAILABLE" says "Vogt ist Montag 08:00-09:30 nicht verfügbar (Dienstreise)"

  Scenario: A date-limited unavailability does not apply outside its weeks
    When I patch "/courses/e4" with:
      """
      {"weeks": [1, 2]}
      """
    And I put "/sessions/e4-g1p1/placement" with:
      """
      {"day": 0, "slot": 0}
      """
    Then the response status is 200
    And the conflicts do not contain "LECTURER_UNAVAILABLE"

  Scenario: Parallel groups of the same course are no cohort overlap
    When I put "/sessions/e2-g2p1/placement" with:
      """
      {"day": 2, "slot": 3}
      """
    Then the conflicts do not contain "COHORT_OVERLAP"
    And the conflicts contain "LECTURER_DOUBLE_BOOKED"

  Scenario Outline: Positions outside the grid are rejected with 400
    When I put "/sessions/e5-g1p1/placement" with:
      """
      {"day": <day>, "slot": <slot>}
      """
    Then the response status is 400
    And the error message contains "<parameter>"

    Examples:
      | day | slot | parameter |
      | 5   | 0    | day       |
      | 0   | 6    | slot      |
      | -1  | 0    | day       |

  Scenario: A session can be unscheduled again
    When I delete "/sessions/e1-g1p1/placement"
    Then the response status is 204
    When I request "/courses/e1"
    Then the field "placedCount" is the number 0

  Scenario: The drag preview covers all 30 day and slot combinations
    When I post "/placement-check" with:
      """
      {"sessionId": "e5-g1p1", "termId": "ws2026"}
      """
    Then the response status is 200
    And the response contains 30 entries
