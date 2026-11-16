package ingrid.architecture

import com.tngtech.archunit.base.DescribedPredicate
import com.tngtech.archunit.core.domain.{JavaClass, JavaClasses}
import com.tngtech.archunit.core.domain.JavaClass.Predicates.{resideInAnyPackage, simpleNameStartingWith}
import com.tngtech.archunit.core.importer.{ClassFileImporter, ImportOption}
import com.tngtech.archunit.lang.ArchRule
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.{classes, noClasses, noFields}
import com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import ingrid.commons.Snapshot

/** Architecture guardrails from ADR-0002 (vertical slices) and ADR-0005 (ArchUnit), checked on the
  * bytecode produced by `scalac`.
  *
  * The ADRs use the placeholder packages `roombooking`, `ui` and `repository`. The rules below apply
  * the same guardrails to the packages that actually exist:
  *
  *   - `ingrid` (root): composition root (`Api`, `Main`) - the only place that knows every slice.
  *   - `ingrid.commons`: shared base types, no business logic, knows no other package.
  *   - `ingrid.http`: web cross-cutting concerns (parameters, error mapping), knows no slice.
  *   - `ingrid.persistence`: the adapter behind the `SnapshotRepository` port (ADR-0008); only the
  *     composition root may know it, so the database stays replaceable.
  *   - `ingrid.scheduling`: core slice, its public interface is used by the feature slices.
  *   - feature slices: `masterdata`, `rooms`, `lecturers`, `cohorts`, `plans`, `courses`.
  *
  * ArchUnit fails a rule whose `that()` part matches no class at all, so a renamed package makes
  * the rule fail instead of passing silently.
  */
final class ArchitectureSpec extends AnyWordSpec with Matchers:

  private val featureSlices: Seq[String] =
    Seq("masterdata", "rooms", "lecturers", "cohorts", "plans", "courses").map(p => s"ingrid.$p..")

  private val allSlices: Seq[String] = featureSlices :+ "ingrid.scheduling.."

  /** Production classes only - test classes would otherwise form slices of their own. */
  private lazy val production: JavaClasses =
    new ClassFileImporter()
      .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
      .importPackages("ingrid")

  private def check(rule: ArchRule): Unit = rule.check(production)

  private val sharedPackages: DescribedPredicate[JavaClass] =
    resideInAnyPackage("ingrid.commons..", "ingrid.http..", "ingrid.scheduling..")

  "The imported production code" should {

    "contain the composition root and every slice, but no test classes" in {
      val packages = production.toArray(Array.empty[JavaClass]).map(_.getPackageName).toSet
      packages should contain allOf (
        "ingrid",
        "ingrid.commons",
        "ingrid.http",
        "ingrid.scheduling",
        "ingrid.masterdata",
        "ingrid.rooms",
        "ingrid.lecturers",
        "ingrid.cohorts",
        "ingrid.plans",
        "ingrid.courses",
        "ingrid.persistence"
      )
      packages should contain noneOf ("ingrid.api", "ingrid.support", "ingrid.architecture", "ingrid.bdd")
    }
  }

  "commons (ADR-0002 guardrail 1 and 2, ADR-0005 rule 1)" should {

    "not depend on any slice, on http or on the composition root" in check(
      noClasses()
        .that()
        .resideInAPackage("ingrid.commons..")
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage((allSlices ++ Seq("ingrid.http..", "ingrid"))*)
        .because("commons is a one-way street: slices may use it, it must never know them")
    )

    "stay free of the web framework" in check(
      noClasses()
        .that()
        .resideInAPackage("ingrid.commons..")
        .should()
        .dependOnClassesThat()
        .resideInAPackage("org.http4s..")
        .because("ApiError keeps the status as an Int so that the translation stays in ingrid.http")
    )
  }

  "http (layer discipline, ADR-0005 rule 4)" should {

    "not depend on any slice or on the composition root" in check(
      noClasses()
        .that()
        .resideInAPackage("ingrid.http..")
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage((allSlices :+ "ingrid")*)
        .because("the slices use http, so http knowing a slice would create a package cycle")
    )
  }

  "The slices (ADR-0002 guardrail 4, ADR-0005 rule 2)" should {

    "not depend on each other, except on commons, http and the scheduling interface" in check(
      slices()
        .matching("ingrid.(*)..")
        .namingSlices("slice '$1'")
        .should()
        .notDependOnEachOther()
        .ignoreDependency(DescribedPredicate.alwaysTrue[JavaClass](), sharedPackages)
        .because("feature slices communicate only via the public interface of the scheduling slice")
    )

    "not depend on the composition root" in check(
      noClasses()
        .that()
        .resideOutsideOfPackage("ingrid")
        .and()
        .resideInAPackage("ingrid..")
        .should()
        .dependOnClassesThat()
        .resideInAPackage("ingrid")
        .because("only Api and Main compose the slices; nothing may depend back on them")
    )

    "keep the scheduling slice independent of the feature slices" in check(
      noClasses()
        .that()
        .resideInAPackage("ingrid.scheduling..")
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage(featureSlices*)
    )
  }

  "persistence (ADR-0008)" should {

    "be known to the composition root only" in check(
      noClasses()
        .that()
        .resideInAPackage("ingrid..")
        .and()
        .resideOutsideOfPackages("ingrid", "ingrid.persistence..")
        .should()
        .dependOnClassesThat()
        .resideInAPackage("ingrid.persistence..")
        .because("only Main wires the adapter; the slices see the SnapshotRepository port instead")
    )

    "not depend on any slice or on the composition root" in check(
      noClasses()
        .that()
        .resideInAPackage("ingrid.persistence..")
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage((allSlices :+ "ingrid")*)
        .because("the adapter knows the domain types in commons and nothing else")
    )

    // Keeping the snapshot cached is reversible exactly as long as nobody but the store holds one
    // across requests: a scoped, per-request load then stays a change inside the adapter.
    // The rule is allowed to match nothing - that is in fact the state it protects.
    "leave the Snapshot to the store: no field of that type outside commons" in check(
      noFields()
        .that()
        .haveRawType(classOf[Snapshot])
        .should()
        .beDeclaredInClassesThat()
        .resideOutsideOfPackage("ingrid.commons..")
        .allowEmptyShould(true)
    )
  }

  "The whole code base (ADR-0005 rule 3)" should {

    "be free of package cycles" in check(
      slices().matching("ingrid.(*)..").namingSlices("slice '$1'").should().beFreeOfCycles()
    )
  }

  "The planning rules of the scheduling slice" should {

    // ArchUnit evaluates and()/or() strictly from left to right, so the name alternatives are
    // combined into one predicate first.
    val pureRules: DescribedPredicate[JavaClass] =
      simpleNameStartingWith("ConflictRules")
        .or(simpleNameStartingWith("Projections"))
        .or(simpleNameStartingWith("SessionPlan"))

    "stay side-effect free (no effect system, no HTTP)" in check(
      classes()
        .that(pureRules)
        .and()
        .resideInAPackage("ingrid.scheduling..")
        .should()
        .onlyDependOnClassesThat()
        .resideOutsideOfPackages("cats.effect..", "org.http4s..")
        .because("ConflictRules, Projections and SessionPlan are the pure public interface of the slice")
    )
  }
