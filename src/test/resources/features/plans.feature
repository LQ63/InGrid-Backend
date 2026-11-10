Feature: Plans and the CSV export
  As a study program director
  I want to create a plan per cohort, copy a previous plan and export it
  so that the timetable can be handed over and reused in the next term.

  Background:
    Given the demo data is loaded

  Scenario: A single plan shows its cohort, term and counters
    When I request "/plans/p1"
    Then the response status is 200
    And the field "cohort.label" is "INF 3"
    And the field "term.label" is "WiSe 2026/27"
    And the field "eventCount" is the number 13
    And the field "conflictCount" is the number 1

  Scenario: Plans can be filtered by term
    When I request "/plans?termId=ws2026"
    Then the response lists the ids "p1, p2, p3"
    When I request "/plans?termId=ss2027"
    Then the response contains 0 entries
    When I request "/plans?termId=ws1999"
    Then the response status is 404

  Scenario: Plans of terms whose lecture period is over count as past
    Given today is "2027-04-15"
    When I request "/plans?past=true"
    Then the response lists the ids "p1, p2, p3"

  Scenario: The time stamp of a new plan comes from the system clock
    Given the API uses the system clock
    When I post "/plans" with:
      """
      {"termId": "ws2026", "cohortId": "inf1", "source": {"type": "catalog"}}
      """
    Then the response status is 201
    And the field "updatedAt" matches "\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}[+-]\d{2}:\d{2}"
    And the system clock reports today's date as an ISO date

  Scenario: Plan IDs keep following the p<n> scheme next to imported foreign IDs
    Given the state also contains a plan with the id "import-7" for cohort "winf3"
    When I post "/plans" with:
      """
      {"termId": "ws2026", "cohortId": "inf1", "source": {"type": "catalog"}}
      """
    Then the field "id" is "p4"

  Scenario: Copied courses get new e<n> IDs even next to imported foreign IDs
    Given the state also contains a course with the id "LSF-4711" for cohort "inf5"
    When I post "/plans" with:
      """
      {"termId": "ws2026", "cohortId": "inf1", "source": {"type": "copy", "planId": "p1"}}
      """
    Then the response status is 201
    When I request "/plans/p4/courses"
    Then the response contains the id "e27"

  Scenario: A plan without courses cannot serve as a template
    When I post "/cohorts" with:
      """
      {"programId": "ds", "semester": 3, "termId": "ws2026"}
      """
    And I post "/plans" with:
      """
      {"termId": "ws2026", "cohortId": "ds3", "source": {"type": "catalog"}}
      """
    And I post "/cohorts" with:
      """
      {"programId": "winf", "semester": 5, "termId": "ws2026"}
      """
    And I post "/plans" with:
      """
      {"termId": "ws2026", "cohortId": "winf5", "source": {"type": "copy", "planId": "p4"}}
      """
    Then the response status is 400
    And the error message contains "p4"

  Scenario: The CSV export lists the weeks of block courses
    When I post "/plans" with:
      """
      {"termId": "ws2026", "cohortId": "inf5", "source": {"type": "catalog"}}
      """
    And I request "/plans/p4/export.csv"
    Then the response status is 200
    And the header "Content-Disposition" is 'attachment; filename="INF5_WiSe2026-27.csv"'
    And the body contains ";1 2 3;"
    And the body contains ";alle;"

  Scenario: The CSV export quotes fields with separators and quotes
    When I post "/courses" with:
      """
      {"title": "Seminar \"Clean Code\"; Part 1", "type": "SEMINAR", "cohortId": "inf3"}
      """
    And I request "/plans/p1/export.csv"
    Then the body contains '"Seminar ""Clean Code""; Part 1"'
