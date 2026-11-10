Feature: Room availability for a session
  As an academic planner
  I want to see which rooms can host a session at a given time and why the others cannot
  so that I can pick a room from the dropdown in the detail panel.

  Background:
    Given the demo data is loaded

  Scenario: Only free rooms are offered by default
    # Software Engineering expects 140 participants; C 0.01 is occupied on Monday 08:00.
    When I request "/rooms/available?sessionId=e5-g1p1&day=0&slot=0"
    Then the response status is 200
    And the values of "room.id" are "a-1.01, a-1.02"
    And every entry has the field "status" set to "free"

  Scenario: With includeUnsuitable every room is listed with status and reason
    When I request "/rooms/available?sessionId=e5-g1p1&day=0&slot=0&includeUnsuitable=true"
    Then the response contains 13 entries
    And the entry with "room.id" "c-0.01" has the field "status" set to "occupied"
    And the entry with "room.id" "c-0.01" has the field "occupiedBySessionId" set to "e10-g1p1"
    And the entry with "room.id" "c-0.01" has the field "reason" set to "belegt durch Einführung in die Programmierung"
    And the entry with "room.id" "a-2.16" has the field "status" set to "too_small"
    And the entry with "room.id" "a-2.16" has the field "reason" set to "zu klein (24 Plätze, 140 TN)"

  Scenario: Lecture halls are unsuitable for a lab course
    # Rechnernetze lab (PRAKTIKUM, 20 participants) on Tuesday 15:45, a slot without other sessions.
    When I request "/rooms/available?sessionId=e7-g1p1&day=1&slot=4&includeUnsuitable=true"
    Then the entry with "room.id" "c-0.01" has the field "status" set to "unsuitable"
    And the entry with "room.id" "c-0.01" has the field "reason" set to "HOERSAAL ist für PRAKTIKUM nicht geeignet"
    And the entry with "room.id" "b-1.20" has the field "status" set to "free"
    And the entry with "room.id" "b-1.21" has the field "status" set to "too_small"

  Scenario: Rooms that are not used for teaching are never suitable
    Given an additional room "x-0.01" of type "BESPRECHUNGSZIMMER" with 200 seats
    When I request "/rooms/available?sessionId=e5-g1p1&day=4&slot=4&includeUnsuitable=true"
    Then the entry with "room.id" "x-0.01" has the field "status" set to "unsuitable"

  Scenario Outline: Missing or invalid parameters are rejected with 400
    When I request "<path>"
    Then the response status is 400
    And the error message contains "<parameter>"

    Examples:
      | path                                                    | parameter         |
      | /rooms/available?day=0&slot=0                           | sessionId         |
      | /rooms/available?sessionId=e5-g1p1&slot=0               | day               |
      | /rooms/available?sessionId=e5-g1p1&day=monday&slot=0    | day               |
      | /rooms/available?sessionId=e5-g1p1&day=5&slot=0         | day               |
      | /rooms/available?sessionId=e5-g1p1&day=0&slot=6         | slot              |
      | /rooms/available?sessionId=e5-g1p1&day=0&slot=0&includeUnsuitable=maybe | includeUnsuitable |

  Scenario: An unknown session is rejected with 404
    When I request "/rooms/available?sessionId=xx&day=0&slot=0"
    Then the response status is 404

  Scenario: A session whose course no longer exists is rejected with 404
    Given the state contains a session "ghost-g1p1" of the missing course "ghost"
    When I request "/rooms/available?sessionId=ghost-g1p1&day=0&slot=0"
    Then the response status is 404
    And the error message contains "ghost-g1p1"
