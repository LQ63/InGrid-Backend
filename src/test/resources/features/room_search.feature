Feature: Room search and filtering
  As an academic planner
  I want to find rooms without typing their exact name and narrow the list with filters
  so that I quickly find a suitable room (FR-SF-01, FR-SF-02).

  Background:
    Given the demo data is loaded

  Scenario Outline: Room search ignores hyphens, underscores, whitespace and case (FR-SF-01)
    When I request "/rooms?q=<query>"
    Then the response status is 200
    And the response lists the ids "a-2.14"

    Examples:
      | query    |
      | a2.14    |
      | A-2.14   |
      | A%202.14 |
      | a_2.14   |

  Scenario: Room search supports partial matches (FR-SF-01)
    When I request "/rooms?q=b0"
    Then the response lists the ids "b-0.08, b-0.09"

  Scenario: Filtering by room type hides other room types (FR-SF-02)
    When I request "/rooms?type[]=PC_POOL"
    Then the response lists the ids "b-0.08, b-0.09"

  Scenario: Combined filters are evaluated as a logical AND (FR-SF-02)
    When I request "/rooms?type[]=SEMINARRAUM&minCapacity=40"
    Then the response lists the ids "c-3.01, c-3.02, a-2.14"

  Scenario: Rooms can be filtered by a free day and slot within a term
    When I request "/rooms?freeDay=0&freeSlot=0&termId=ws2026"
    Then the response status is 200
    And the response does not contain the id "c-0.01"
    And the response contains the id "a-1.01"

  Scenario: Without a slot a room must be free on the whole day
    When I request "/rooms?freeDay=0&termId=ws2026"
    Then the response does not contain the id "a-1.02"
    And the response contains the id "c-3.01"

  Scenario: The occupancy of a room is computed from the placements of the term
    When I request "/rooms?termId=ws2026"
    Then the entry with "id" "a-1.02" has the field "usedSlots" set to "5"
    And the entry with "id" "a-1.02" has the field "totalSlots" set to "30"

  Scenario Outline: Invalid filter values are rejected with 400
    When I request "<path>"
    Then the response status is 400
    And the error code is "VALIDATION_ERROR"
    And the error message contains "<parameter>"

    Examples:
      | path                         | parameter   |
      | /rooms?freeDay=9             | freeDay     |
      | /rooms?freeDay=0&freeSlot=6  | freeSlot    |
      | /rooms?minCapacity=many      | minCapacity |
      | /rooms?type[]=GARTENHAUS     | type[]      |
      | /rooms?feature[]=TELEPORTER  | feature[]   |
      | /rooms?building=Z            | building    |

  Scenario: An unknown term is rejected with 404
    When I request "/rooms?termId=ws1999"
    Then the response status is 404
    And the error code is "NOT_FOUND"
