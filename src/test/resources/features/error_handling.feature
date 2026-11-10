Feature: Error responses
  As a frontend developer
  I want every error to be answered with the JSON error structure of the API
  so that the client can always show a meaningful message.

  Background:
    Given the demo data is loaded

  Scenario: An unknown path is answered with a JSON 404
    When I request "/does-not-exist"
    Then the response status is 404
    And the error code is "NOT_FOUND"

  Scenario: A request body of the wrong shape is answered with a JSON 400
    When I put "/sessions/e5-g1p1/placement" with:
      """
      {"day": "Monday", "slot": 0}
      """
    Then the response status is 400
    And the error code is "VALIDATION_ERROR"

  Scenario: An unexpected technical failure is answered with a JSON 500 without internals
    Given the storage returns a corrupted list of terms
    When I request "/terms"
    Then the response status is 500
    And the error code is "INTERNAL_ERROR"
    And the body does not contain "NullPointerException"
