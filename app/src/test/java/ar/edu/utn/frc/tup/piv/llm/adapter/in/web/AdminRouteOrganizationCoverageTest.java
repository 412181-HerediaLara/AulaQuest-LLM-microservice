package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static java.util.Map.entry;
import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Walks every ADMIN route ({@code /admin/**} and {@code /model-assignments/**})
 * and fails unless its handler is either isolated by organization, with the IT
 * that proves it, or listed as pending with the PR that closes it.
 *
 * <p>A handler is matched as {@code Controller#method} first and then as
 * {@code Controller}. A new admin route never lands silently: the walk fails
 * until it is classified, and an entry whose route disappeared fails too.
 */
class AdminRouteOrganizationCoverageTest {
  private static final String BASE_PACKAGE = "ar.edu.utn.frc.tup.piv.llm";
  private static final String IT_PACKAGE = BASE_PACKAGE + ".it.";
  private static final List<String> ADMIN_PREFIXES = List.of("/api/llm/admin/", "/api/llm/model-assignments");

  private static final String PR3_INSTITUTIONAL =
      "PR 3: contenido institucional (rúbricas, golden sets, calibración, skills) sin organización propia";
  private static final String PR4_POLICIES = "PR 4: políticas de plataforma sin organización propia";

  /** Handlers whose data is filtered by the caller's organization, with the IT that proves it. */
  private static final Map<String, String> ISOLATED = Map.ofEntries(
      entry("ProviderCredentialAdminController", "AdminProviderOrganizationIsolationIT"),
      entry("AiConsumptionController", "AdminProviderOrganizationIsolationIT"),
      entry("AdminCalibrationDraftController", "AdministrativeOrganizationIsolationIT"),
      entry("ModelAssignmentController", "ModelOrganizationIsolationIT"),
      entry("CourseModelAssignmentController#overrides", "ModelOrganizationIsolationIT"),
      entry("GatewayUsageController", "ModelOrganizationIsolationIT"),
      entry("AdminCreditController", "ModelOrganizationIsolationIT"),
      entry("AiCredentialFundsController", "AdminProviderOrganizationIsolationIT"),
      entry("ModerationProvidersAdminController", "ModelOrganizationIsolationIT"));

  /** Handlers still shared between organizations, each with the PR that closes it. */
  private static final Map<String, String> PENDING = Map.ofEntries(
      entry("ProviderCredentialController",
          "PR 3, punto 5: slots, evaluador vigente y objetivo de calibración siguen siendo uno solo"),
      entry("AdminGoldenSetController", PR3_INSTITUTIONAL),
      entry("AdminGoldenSetAuthoringController", PR3_INSTITUTIONAL),
      entry("AdminGoldenSetConfirmationController", PR3_INSTITUTIONAL),
      entry("AdminRubricAssistController", PR3_INSTITUTIONAL),
      entry("AdminRubricAuthoringController", PR3_INSTITUTIONAL),
      entry("RubricTemplateController", PR3_INSTITUTIONAL),
      entry("RubricTemplateDetailedPromptController", PR3_INSTITUTIONAL),
      entry("InstitutionalCalibrationController", PR3_INSTITUTIONAL),
      entry("InstitutionalCalibrationMetricsController", PR3_INSTITUTIONAL),
      entry("CalibrationManualVerificationController", PR3_INSTITUTIONAL),
      entry("SkillIncidentReprocessingController", PR3_INSTITUTIONAL),
      entry("ModerationCorpusAdminController", PR4_POLICIES),
      entry("ModerationGoldenAdminController", PR4_POLICIES),
      entry("ModerationPolicyAdminController", PR4_POLICIES),
      entry("ModerationPolicyCalibrationController", PR4_POLICIES),
      entry("RagBenchmarkController", PR4_POLICIES),
      entry("RagSupportPolicyController", PR4_POLICIES),
      entry("CourseBudgetController", "PR 4, punto 2: revisar el presupuesto del curso"),
      entry("ModelDeploymentController#listAdapters", "Global por diseño (M12): model_adapters no es de nadie"));

  private static final Set<String> HANDLERS = new TreeSet<>();
  private static final Set<String> MATCHED = new HashSet<>();

  @BeforeAll
  static void collectAdminRoutes() {
    StandardEnvironment env = new StandardEnvironment();
    env.getPropertySources().addFirst(new MapPropertySource("test", Map.of(
        "app.api.private-path", "/api/llm",
        "app.api.public-path", "/api/llm/public",
        "llm.generator.jobs.enabled", "true",
        "llm.evaluation.detailed-prompt.enabled", "true")));
    var scanner = new ClassPathScanningCandidateComponentProvider(false);
    scanner.setEnvironment(env);
    scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
    for (BeanDefinition definition : scanner.findCandidateComponents(BASE_PACKAGE)) {
      Class<?> controller = classOf(definition.getBeanClassName());
      RequestMapping classMapping = AnnotatedElementUtils.findMergedAnnotation(controller, RequestMapping.class);
      String[] bases = classMapping == null || classMapping.path().length == 0
          ? new String[] {""} : classMapping.path();
      for (Method method : controller.getDeclaredMethods()) {
        RequestMapping mapping = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
        if (mapping != null && isAdmin(env, bases, mapping)) {
          HANDLERS.add(controller.getSimpleName() + "#" + method.getName());
        }
      }
    }
  }

  @Test
  void theWalkFindsTheAdminRoutes() {
    assertThat(HANDLERS).as("handlers ADMIN detectados").hasSizeGreaterThan(80);
  }

  @Test
  void everyAdminRouteIsIsolatedOrPendingWithItsPr() {
    List<String> unclassified = HANDLERS.stream().filter(handler -> classification(handler) == null).toList();
    assertThat(unclassified)
        .as("ruta ADMIN sin control de organización ni PR que la cierre")
        .isEmpty();
  }

  @Test
  void everyEntryStillNamesAnAdminRoute() {
    HANDLERS.forEach(AdminRouteOrganizationCoverageTest::classification);
    Set<String> listed = new HashSet<>(ISOLATED.keySet());
    listed.addAll(PENDING.keySet());
    assertThat(MATCHED).as("entradas que ya no corresponden a una ruta ADMIN")
        .containsExactlyInAnyOrderElementsOf(listed);
  }

  @Test
  void everyIsolatedRouteNamesAnExistingProof() {
    assertThat(ISOLATED.values()).allSatisfy(proof -> assertThat(classOf(IT_PACKAGE + proof)).isNotNull());
  }

  @Test
  void noHandlerIsBothIsolatedAndPending() {
    assertThat(ISOLATED.keySet()).doesNotContainAnyElementsOf(PENDING.keySet());
  }

  private static String classification(String handler) {
    String controller = handler.substring(0, handler.indexOf('#'));
    for (String key : List.of(handler, controller)) {
      String found = ISOLATED.containsKey(key) ? ISOLATED.get(key) : PENDING.get(key);
      if (found != null) {
        MATCHED.add(key);
        return found;
      }
    }
    return null;
  }

  private static boolean isAdmin(StandardEnvironment env, String[] bases, RequestMapping mapping) {
    String[] paths = mapping.path().length == 0 ? new String[] {""} : mapping.path();
    for (String base : bases) {
      for (String path : paths) {
        String resolved = env.resolvePlaceholders(base + path);
        if (ADMIN_PREFIXES.stream().anyMatch(resolved::startsWith)) {
          return true;
        }
      }
    }
    return false;
  }

  private static Class<?> classOf(String className) {
    try {
      return Class.forName(className);
    } catch (ClassNotFoundException e) {
      throw new IllegalStateException(e);
    }
  }
}
