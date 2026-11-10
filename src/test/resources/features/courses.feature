Feature: Courses, exercise groups and the SWS rule
  As an academic planner
  I want to create courses, split them into groups and link exercises to lectures
  so that every group can be scheduled independently (FR-SCH-02, FR-SCH-04).

  Background:
    Given the demo data is loaded

  Scenario: A 3 SWS course gets two sessions per group but keeps its nominal SWS (FR-SCH-04)
    When I post "/courses" with:
      """
      {"title": "Labor", "type": "PRAKTIKUM", "cohortId": "inf5", "sws": 3, "groups": 2}
      """
    Then the response status is 201
    And the field "sws" is the number 3
    And the field "sessionCount" is the number 4
    And the field "sessions.0.sws" is the number 2
    And the field "sessions.1.sws" is the number 1
    And the field "sessions.1.label" is "Gr. 1 - Teil 2"

  Scenario: An exercise can be linked to its lecture when it is created
    When I post "/courses" with:
      """
      {"title": "Künstliche Intelligenz", "type": "UEBUNG", "cohortId": "inf5", "parentId": "e15"}
      """
    Then the response status is 201
    And the field "id" is "e27"
    And the field "parent.title" is "Künstliche Intelligenz"
    When I request "/courses/e15/children"
    Then the response lists the ids "e27"

  Scenario: Linking to an unknown lecture is rejected with 404
    When I post "/courses" with:
      """
      {"title": "X", "type": "UEBUNG", "cohortId": "inf5", "parentId": "e999"}
      """
    Then the response status is 404

  Scenario Outline: Invalid group or SWS values are rejected with 400
    When I post "/courses" with:
      """
      {"title": "X", "type": "VORLESUNG", "cohortId": "inf5", "<field>": <value>}
      """
    Then the response status is 400
    And the error message contains "<field>"

    Examples:
      | field  | value |
      | groups | 0     |
      | sws    | 0     |
      | sws    | -2    |

  Scenario: Adding a group keeps the existing placements (FR-SCH-02)
    When I patch "/courses/e2" with:
      """
      {"groups": 5}
      """
    Then the field "sessionCount" is the number 5
    And the field "sessions.0.placement.room.id" is "a-2.14"
    And the field "sessions.4.placement" is null

  Scenario: Removing groups removes their sessions (FR-SCH-02)
    When I patch "/courses/e2" with:
      """
      {"groups": 2}
      """
    And I request "/courses/e2/sessions"
    Then the response lists the ids "e2-g1p1, e2-g2p1"

  Scenario: Deleting a lecture with exercises requires cascade
    When I delete "/courses/e1"
    Then the response status is 409
    When I delete "/courses/e1?cascade=true"
    Then the response status is 204
    When I request "/courses/e2"
    Then the response status is 404

  Scenario: Course IDs keep following the e<n> scheme next to imported foreign IDs
    Given the state also contains a course with the id "LSF-4711" for cohort "inf1"
    When I post "/courses" with:
      """
      {"title": "Verteilte Systeme", "type": "VORLESUNG", "cohortId": "inf5"}
      """
    Then the field "id" is "e27"
    And the stored state contains 28 courses
