package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static java.util.Map.entry;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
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

  /** Handlers whose data is filtered by the caller's organization, with the IT that proves it. */
  private static final Map<String, String> ISOLATED = Map.ofEntries(
      entry("ProviderCredentialAdminController", "AdminProviderOrganizationIsolationIT"),
      entry("AiConsumptionController", "AdminProviderOrganizationIsolationIT"),
      entry("AdminPersonalKeyController", "PersonalKeyActivationLifecycleIT"),
      entry("AdminCalibrationDraftController", "AdministrativeOrganizationIsolationIT"),
      entry("ModelAssignmentController", "ModelOrganizationIsolationIT"),
      entry("CourseModelAssignmentController#overrides", "ModelOrganizationIsolationIT"),
      entry("GatewayUsageController", "ModelOrganizationIsolationIT"),
      entry("AdminCreditController", "ModelOrganizationIsolationIT"),
      entry("AiCredentialFundsController", "AdminProviderOrganizationIsolationIT"),
      entry("ModerationProvidersAdminController", "ModelOrganizationIsolationIT"),
      entry("RubricTemplateController", "InstitutionalOrganizationIsolationIT"),
      entry("RubricTemplateDetailedPromptController", "InstitutionalOrganizationIsolationIT"),
      entry("InstitutionalCalibrationMetricsController", "InstitutionalOrganizationIsolationIT"),
      entry("AdminGoldenSetController", "InstitutionalOrganizationIsolationIT"),
      entry("InstitutionalCalibrationController", "InstitutionalOrganizationIsolationIT"),
      entry("AdminGoldenSetAuthoringController", "InstitutionalRubricAuthoringIT"),
      entry("AdminGoldenSetConfirmationController", "InstitutionalRubricAuthoringIT"),
      entry("AdminRubricAssistController", "InstitutionalRubricAuthoringIT"),
      entry("AdminRubricAuthoringController", "InstitutionalRubricAuthoringIT"),
      entry("ProviderCredentialController", "AdminProviderOrganizationIsolationIT"),
      entry("CalibrationManualVerificationController", "WorkerOrganizationIsolationIT"),
      entry("SkillIncidentReprocessingController", "InstitutionalOrganizationIsolationIT"),
      entry("ModerationCorpusAdminController", "PolicyOrganizationIsolationIT"),
      entry("ModerationGoldenAdminController", "PolicyOrganizationIsolationIT"),
      entry("ModerationPolicyAdminController", "PolicyOrganizationIsolationIT"),
      entry("ModerationPolicyCalibrationController", "PolicyOrganizationIsolationIT"),
      entry("RagBenchmarkController", "PolicyOrganizationIsolationIT"),
      entry("RagSupportPolicyController", "PolicyOrganizationIsolationIT"),
      entry("CourseBudgetController", "PolicyOrganizationIsolationIT"),
      entry("FunctionModeController", "FunctionModeAdminIT"),
      entry("ByokModelAdminController", "ByokModelAdminIT"),
      entry("ByokProviderAdminController", "ByokProviderAdminIT"),
      entry("StudentKeySettingsController", "StudentKeySwitchesIT"),
      entry("NotebookInstitutionSettingsController", "NotebookInstitutionSettingsIT"),
      entry("PracticalGraderModelsController", "PracticalGraderModelsAdminIT"),
      entry("CoursePracticalGraderBudgetController", "CoursePracticalGraderBudgetIT"));

  /** Handlers that are the same for every organization, by design, each with its reason. */
  private static final Map<String, String> GLOBAL = Map.ofEntries(
      entry("ModelDeploymentController#listAdapters", "Global por diseño (M12): model_adapters no es de nadie"));

  private static final Map<String, Set<String>> ROUTES = new HashMap<>();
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
          String handler = controller.getSimpleName() + "#" + method.getName();
          HANDLERS.add(handler);
          ROUTES.put(handler, adminPaths(env, bases, mapping));
        }
      }
    }
  }

  @Test
  void theWalkFindsTheAdminRoutes() {
    assertThat(HANDLERS).as("handlers ADMIN detectados").hasSizeGreaterThan(80);
  }

  @Test
  void everyAdminRouteIsIsolatedOrGlobalWithItsReason() {
    List<String> unclassified = HANDLERS.stream().filter(handler -> classification(handler) == null).toList();
    assertThat(unclassified)
        .as("ruta ADMIN sin control de organización ni razón para ser global")
        .isEmpty();
  }

  @Test
  void everyEntryStillNamesAnAdminRoute() {
    HANDLERS.forEach(AdminRouteOrganizationCoverageTest::classification);
    Set<String> listed = new HashSet<>(ISOLATED.keySet());
    listed.addAll(GLOBAL.keySet());
    assertThat(MATCHED).as("entradas que ya no corresponden a una ruta ADMIN")
        .containsExactlyInAnyOrderElementsOf(listed);
  }

  @Test
  void everyIsolatedRouteNamesAnExistingProof() {
    Set<String> missing = new TreeSet<>();
    ISOLATED.forEach((key, proof) -> {
      classOf(IT_PACKAGE + proof);
      String source = proofSource(proof);
      Set<String> paths = new HashSet<>();
      ROUTES.forEach((handler, routes) -> {
        if (handler.equals(key) || handler.startsWith(key + "#")) {
          paths.addAll(routes);
        }
      });
      assertThat(paths).as("rutas ADMIN para %s", key).isNotEmpty();
      if (paths.stream().noneMatch(source::contains)) {
        missing.add(key + " -> " + proof + " " + paths);
      }
    });
    assertThat(missing).as("ITs que no mencionan ninguna ruta del controlador").isEmpty();
  }

  @Test
  void noHandlerIsBothIsolatedAndPending() {
    assertThat(ISOLATED.keySet()).doesNotContainAnyElementsOf(GLOBAL.keySet());
  }

  private static String classification(String handler) {
    String controller = handler.substring(0, handler.indexOf('#'));
    for (String key : List.of(handler, controller)) {
      String found = ISOLATED.containsKey(key) ? ISOLATED.get(key) : GLOBAL.get(key);
      if (found != null) {
        MATCHED.add(key);
        return found;
      }
    }
    return null;
  }

  private static boolean isAdmin(StandardEnvironment env, String[] bases, RequestMapping mapping) {
    return !adminPaths(env, bases, mapping).isEmpty();
  }

  private static Set<String> adminPaths(StandardEnvironment env, String[] bases, RequestMapping mapping) {
    Set<String> result = new HashSet<>();
    String[] paths = mapping.path().length == 0 ? new String[] {""} : mapping.path();
    for (String base : bases) {
      for (String path : paths) {
        String resolved = env.resolvePlaceholders(base + path);
        if (ADMIN_PREFIXES.stream().anyMatch(resolved::startsWith)) {
          int variable = resolved.indexOf('{');
          result.add(variable < 0 ? resolved : resolved.substring(0, variable));
        }
      }
    }
    return result;
  }

  private static String proofSource(String proof) {
    Path relative = Path.of("src", "test", "java", BASE_PACKAGE.replace('.', '/'), "it", proof + ".java");
    Path module = Path.of(System.getProperty("user.dir"));
    Path source = module.resolve(relative);
    if (!Files.isRegularFile(source)) {
      source = module.resolve("app").resolve(relative);
    }
    try {
      String content = Files.readString(source);
      var constants = Pattern.compile("static final String (\\w+) = \"([^\"]+)\"").matcher(content);
      String expanded = content;
      while (constants.find()) {
        expanded = expanded.replaceAll("\\b" + constants.group(1) + "\\b",
            java.util.regex.Matcher.quoteReplacement("\"" + constants.group(2) + "\""));
      }
      return expanded.replaceAll("\"\\s*\\+\\s*\"", "");
    } catch (IOException e) {
      throw new IllegalStateException("No se pudo leer el IT " + source, e);
    }
  }

  private static Class<?> classOf(String className) {
    try {
      // Sin inicializar: los *IT levantan Postgres en un bloque estático y esto es un test unitario.
      return Class.forName(className, false, AdminRouteOrganizationCoverageTest.class.getClassLoader());
    } catch (ClassNotFoundException e) {
      throw new IllegalStateException(e);
    }
  }
}
