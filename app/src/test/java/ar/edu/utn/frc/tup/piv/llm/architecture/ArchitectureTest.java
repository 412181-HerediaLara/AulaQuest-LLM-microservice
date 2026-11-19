package ar.edu.utn.frc.tup.piv.llm.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.library.freeze.FreezingArchRule;
import com.tngtech.archunit.library.freeze.ViolationLineMatcher;
import com.tngtech.archunit.library.freeze.ViolationStore;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Hace cumplir ADR-001/ADR-003 (docs/00-gobierno-y-evolucion/adr) y reglas estrictas de Clean
 * Architecture / DDD: - domain es el núcleo: no depende de Spring, Kafka, JDBC/JPA, SDKs de
 * modelos, infrastructure, application ni api. - application no depende de la capa de presentación
 * (api). - adapter.in.web no depende directamente de adapter.out.persistence (orquestado vía
 * application). Jackson en domain es una excepción documentada y queda explícitamente permitido.
 */
class ArchitectureTest {

  private static final String PR_174_PENDING_CLASSES =
      ".*(CalibrationDraftService|CalibrationActivationService|CalibrationEvaluationPrompts|"
          + "CalibrationEvaluationRunner|CalibrationExpirationService|CalibrationRunService|"
          + "CourseGoldenSetService|CourseRubricPackService|DeferredEvaluationRetryWorker|"
          + "EvaluationOutcomeRecorder|EvaluationPresetService|EvaluatorSkillsService|"
          + "ModelInvocationService|RealCalibrationExecutor).*";

  private static final String DEVELOP_ADAPTER_STORE =
      "/archunit_store_develop/7701ee19-04e1-4753-ab37-7166cc199e56";

  private static final String PR_174_PENDING_STORE =
      "/archunit_store_pr174_pendiente/violations.txt";

  private static final ViolationLineMatcher IGNORE_SOURCE_LINE_NUMBERS =
      (first, second) -> normalizeSourceLineNumber(first).equals(normalizeSourceLineNumber(second));

  private static JavaClasses classes;

  @BeforeAll
  static void importClasses() {
    classes =
        new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("ar.edu.utn.frc.tup.piv.llm");
  }

  @Test
  void domainDoesNotDependOnSpring() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("..domain..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage("org.springframework..");
    rule.check(classes);
  }

  @Test
  void domainDoesNotDependOnKafka() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("..domain..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage("org.apache.kafka..");
    rule.check(classes);
  }

  @Test
  void domainDoesNotDependOnProviderSdks() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("..domain..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage(
                "dev.langchain4j..", "com.openai..", "com.anthropic..", "com.google.genai..");
    rule.check(classes);
  }

  @Test
  void domainDoesNotDependOnJdbcOrJpa() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("..domain..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage("java.sql..", "javax.persistence..", "jakarta.persistence..");
    rule.check(classes);
  }

  @Test
  void domainDoesNotDependOnInfrastructure() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("..domain..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("..infrastructure..");
    rule.check(classes);
  }

  @Test
  void domainDoesNotDependOnAdapters() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("..domain..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("..adapter..");
    rule.check(classes);
  }

  @Test
  void domainDoesNotDependOnApplication() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("..domain..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("..application..");
    rule.check(classes);
  }

  @Test
  void domainDoesNotDependOnApi() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("..domain..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("..api..");
    rule.check(classes);
  }

  @Test
  void applicationDoesNotDependOnApi() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("..application..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("..api..");
    rule.check(classes);
  }

  /**
   * Freezes origin/develop debt; PR #174 deltas live in a separate shrink-only snapshot. Exact
   * regeneration steps are in {@code src/test/resources/archunit_stores_README.md}; use a clean
   * origin/develop worktree, temporarily enable creation and update, then reset both flags.
   * Never regenerate on a feature branch; new dependencies must fail instead of extending stores.
   */
  @Test
  void applicationDoesNotDependOnAdaptersBeyondDevelopDebt() {
    ArchRule rule =
        FreezingArchRule.freeze(applicationAdapterDevelopRule())
            .associateViolationLinesVia(IGNORE_SOURCE_LINE_NUMBERS);
    rule.check(classes);
  }

  @Test
  void applicationAdapterDependenciesAddedByPr174DoNotGrow() throws IOException {
    Set<String> developViolations = new HashSet<>(readStore(DEVELOP_ADAPTER_STORE));
    Set<String> pendingViolations = new HashSet<>(readStore(PR_174_PENDING_STORE));
    List<String> newViolations =
        FreezingArchRule.freeze(applicationAdapterDependencyRule())
            .persistIn(new InMemoryShrinkOnlyViolationStore(developViolations))
            .associateViolationLinesVia(IGNORE_SOURCE_LINE_NUMBERS)
            .evaluate(classes)
            .getFailureReport()
            .getDetails();

    assertTrue(
        pendingViolations.containsAll(new HashSet<>(newViolations)),
        () ->
            "PR #174 application-to-adapter debt grew; remove new dependencies instead of "
                + "updating archunit_store_pr174_pendiente: "
                + newViolations.stream()
                    .filter(violation -> !pendingViolations.contains(violation))
                    .toList());
  }

  private static ArchRule applicationAdapterDependencyRule() {
    return noClasses()
        .that()
        .resideInAPackage("..application..")
        .should()
        .dependOnClassesThat()
        .resideInAPackage("..adapter..");
  }

  private static ArchRule applicationAdapterDevelopRule() {
    return noClasses()
        .that()
        .resideInAPackage("..application..")
        .and()
        .haveNameNotMatching(PR_174_PENDING_CLASSES)
        .should()
        .dependOnClassesThat()
        .resideInAPackage("..adapter..");
  }

  private static List<String> readStore(String resource) throws IOException {
    try (InputStream input = ArchitectureTest.class.getResourceAsStream(resource)) {
      if (input == null) {
        throw new IOException("Missing frozen ArchUnit store resource: " + resource);
      }
      return new String(input.readAllBytes(), StandardCharsets.UTF_8)
          .lines()
          .filter(line -> !line.isBlank() && !line.startsWith("#"))
          .toList();
    }
  }

  private static String normalizeSourceLineNumber(String violation) {
    return violation.replaceAll("\\([\\w$.-]+\\.java:\\d+\\)", "(source)");
  }

  private static final class InMemoryShrinkOnlyViolationStore implements ViolationStore {

    private Set<String> violations;

    InMemoryShrinkOnlyViolationStore(Set<String> violations) {
      this.violations = Set.copyOf(violations);
    }

    @Override
    public void initialize(java.util.Properties properties) {
      // The snapshot is loaded from a versioned resource by the test.
    }

    @Override
    public boolean contains(ArchRule rule) {
      return true;
    }

    @Override
    public void save(ArchRule rule, List<String> updatedViolations) {
      Set<String> updated = new HashSet<>(updatedViolations);
      if (!violations.containsAll(updated)) {
        throw new IllegalStateException("The origin/develop violation snapshot cannot grow");
      }
      violations = Set.copyOf(updated);
    }

    @Override
    public List<String> getViolations(ArchRule rule) {
      return List.copyOf(violations);
    }
  }

  @Test
  void webAdapterDoesNotDependOnPersistenceAdapter() {
    // ADR-003 §3: deuda conocida. Tras la integración main↔dev (2026-09-21) estos diez controllers
    // siguen tomando tipos de `adapter.out.persistence` (records anidados de los repositories) en
    // vez de pasar por `application`. La lista solo puede achicarse: no agregar controllers acá.
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("..adapter.in.web..")
            .and()
            .haveNameNotMatching(
                ".*(ProviderCredentialController|InstitutionalCalibrationController"
                    + "|CalibrationActivationController|CalibrationRunController|CourseEvaluationStatusController"
                    + "|CourseGoldenSetController|GoldenSetImportController|GoldenSetUpdateProposalController"
                    + "|ModelAssignmentController|ModelDeploymentController|EvaluatorSkillsController).*")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage("..adapter.out.persistence..");
    rule.check(classes);
  }

  /**
   * E-31: el shadow descarta su salida por construcción. Si el módulo pudiera tocar el outbox/Kafka
   * o las tablas de calibración y evaluaciones reales, una evaluación en sombra podría emitir un
   * score.
   */
  @Test
  void shadowCannotEmitEventsNorTouchRealCalibrationOrEvaluationState() {
    ArchRule rule =
        noClasses()
            .that()
            .resideInAPackage("ar.edu.utn.frc.tup.piv.llm.shadow..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage(
                "..messaging..", "org.apache.kafka..", "org.springframework.kafka..")
            .orShould()
            .dependOnClassesThat(
                com.tngtech.archunit.core.domain.JavaClass.Predicates.belongToAnyOf(
                    ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository
                        .class,
                    ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence
                        .CalibrationCaseResultRepository.class,
                    ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.JdbcCalibrationWorkflowStore
                        .class,
                    ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationWorkflowService.class,
                    ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationActivationService
                        .class));
    rule.check(classes);
  }
}
