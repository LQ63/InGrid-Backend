package ingrid.bdd

import io.cucumber.core.cli.Main as CucumberCli
import org.scalatest.funsuite.AnyFunSuite

/** Runs all Gherkin features under `src/test/resources/features` as part of `mvn test`.
  *
  * Surefire is disabled in this build and the ScalaTest plugin only discovers ScalaTest suites, so
  * this suite starts Cucumber through its command line runner. Because it runs inside the same JVM
  * as the other suites, the scenarios also count towards the scoverage report.
  *
  * Reports:
  *   - console: the `pretty` output with every scenario and step,
  *   - `target/cucumber-reports/cucumber.html`: browsable HTML report,
  *   - `target/cucumber-reports/cucumber.xml`: JUnit XML for CI servers.
  *
  * Undefined or ambiguous steps fail the run, just like failing assertions.
  *
  * To run only a part of the features, set one of these system properties:
  *   - `cucumber.features`, e.g. `classpath:features/plans.feature`,
  *   - `cucumber.filter.tags`, e.g. `@wip` or `not @slow`.
  */
final class CucumberSpec extends AnyFunSuite:

  private val features: String = sys.props.getOrElse("cucumber.features", "classpath:features")

  private val tagFilter: Array[String] =
    sys.props.get("cucumber.filter.tags").toArray.flatMap(tags => Array("--tags", tags))

  private val arguments: Array[String] = Array(
    "--glue",
    "ingrid.bdd",
    "--plugin",
    "pretty",
    "--plugin",
    "html:target/cucumber-reports/cucumber.html",
    "--plugin",
    "junit:target/cucumber-reports/cucumber.xml",
    "--monochrome"
  ) ++ tagFilter :+ features

  test("all Cucumber acceptance scenarios pass") {
    val exitStatus = CucumberCli.run(arguments, getClass.getClassLoader)
    assert(exitStatus == 0, "- at least one scenario failed, see the Cucumber output above")
  }
