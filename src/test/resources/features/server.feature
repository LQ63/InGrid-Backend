Feature: Running the backend server
  As an operator
  I want to start the backend with a configurable address
  so that the Angular frontend on another port can reach it.

  Scenario: The real HTTP server answers cross-origin requests from the frontend
    Given the backend server is running on a free local port
    When a browser from "http://localhost:4200" requests "/terms"
    Then the response status is 200
    And the header "Access-Control-Allow-Origin" is "*"
    And the response contains 2 entries

  Scenario: The entry point loads the demo data and serves requests until it is stopped
    When the backend is started through its entry point on a free port
    Then the backend keeps running until it is stopped
    And the demo data is loaded into a new store

  Scenario: Without configuration the server listens on all interfaces on port 8080
    Then without INGRID_PORT the server listens on port 8080
    And without INGRID_HOST the server binds to "0.0.0.0"

  Scenario Outline: A valid INGRID_PORT is used
    Then INGRID_PORT "<value>" makes the server listen on port <port>

    Examples:
      | value | port  |
      | 9090  | 9090  |
      | 0     | 0     |
      | 65535 | 65535 |

  Scenario Outline: An invalid INGRID_PORT stops the start instead of being ignored
    Then INGRID_PORT "<value>" is rejected with "INGRID_PORT='<value>'"

    Examples:
      | value |
      | 70000 |
      | http  |
      | -1    |

  Scenario: A valid INGRID_HOST is used
    Then INGRID_HOST "127.0.0.1" makes the server bind to "127.0.0.1"

  Scenario: An invalid INGRID_HOST stops the start instead of being ignored
    Then INGRID_HOST "not a host!" is rejected with "INGRID_HOST='not a host!'"
