Feature: Cohorts and lecturers
  As an academic planner
  I want to navigate from a study program to its cohorts and see the lecturers' schedules
  so that I can plan one semester level at a time (FR-NAV-01, FR-NAV-02, FR-SCH-01).

  Background:
    Given the demo data is loaded

  Scenario: Cohorts can be restricted to a term
    When I request "/cohorts?termId=ws2026"
    Then the response contains 6 entries
    When I request "/cohorts?termId=ss2027"
    Then the response contains 0 entries

  Scenario: Cohorts of an unknown term are rejected with 404
    When I request "/cohorts?termId=ws1999"
    Then the response status is 404

  Scenario: Courses of a cohort can be filtered by their planning status
    When I request "/cohorts/inf3/courses?termId=ws2026&status=placed"
    Then the response lists the ids "e1, e3, e6" in any order

  Scenario Outline: Invalid course filters are rejected with 400
    When I request "<path>"
    Then the response status is 400
    And the error message contains "<parameter>"

    Examples:
      | path                                                  | parameter     |
      | /cohorts/inf3/courses?termId=ws2026&day=7             | day           |
      | /cohorts/inf3/courses?termId=ws2026&status=done       | status        |
      | /cohorts/inf3/courses?termId=ws2026&tree=yes          | tree          |
      | /cohorts/inf3/courses?termId=ws2026&includeHidden=1x  | includeHidden |
      | /cohorts?semester=third                               | semester      |

  Scenario: Lecturers can be restricted to a term
    When I request "/lecturers?termId=ws2026"
    Then the response contains 8 entries
    When I request "/lecturers?termId=ws1999"
    Then the response status is 404

  Scenario: A lecturer's schedule in a single week only shows the courses of that week (FR-NAV-02)
    # Hartmann teaches two weekly courses and the block seminar in weeks 1 to 3.
    When I request "/lecturers/hartmann/schedule?termId=ws2026&week=2"
    Then the field "entries" contains 3 entries
    When I request "/lecturers/hartmann/schedule?termId=ws2026&week=8"
    Then the field "entries" contains 2 entries
    And the field "week" is the number 8
