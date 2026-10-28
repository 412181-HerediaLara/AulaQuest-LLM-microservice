package ar.edu.utn.frc.tup.piv.llm.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.p4.authz.AuthzIdentity;
import ar.edu.utn.frc.tup.p4.authz.AuthzProperties;
import ar.edu.utn.frc.tup.p4.authz.DecisionLogger;
import ar.edu.utn.frc.tup.p4.authz.LegacyAuthorization;
import ar.edu.utn.frc.tup.p4.authz.PermissionCache;
import ar.edu.utn.frc.tup.p4.authz.PermissionDeniedException;
import ar.edu.utn.frc.tup.p4.authz.PermissionEvaluator;
import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.PermissionOrganizationAdministration;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import java.lang.reflect.Method;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.core.type.classreading.SimpleMetadataReaderFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Person routes are decided by their permission code: every handler of the service declares one, except the
 * service-to-service and diagnostic handlers listed here, and the legacy roles of each route are exactly the
 * roles develop gave it (checked with the real evaluator, one allowed and one denied role per route).
 */
class PersonRoutePermissionsTest {

  private static final Set<String> TEACHER = Set.of(
      "ADMIN", "GESTOR", "PROFESSOR", "PROFESSOR_READ_ONLY", "TEACHER", "DOCENTE");
  private static final Set<String> TEACHER_ACCOUNT = Set.of("GESTOR", "PROFESSOR", "TEACHER", "DOCENTE");
  private static final Set<String> TEACHER_WITH_LEGACY = Set.of(
      "ADMIN", "GESTOR", "PROFESSOR", "PROFESSOR_READ_ONLY", "TEACHER", "DOCENTE");
  private static final Set<String> TEACHER_ACCOUNT_WITH_LEGACY = Set.of(
      "GESTOR", "PROFESSOR", "PROFESSOR_READ_ONLY", "TEACHER", "DOCENTE");
  private static final Set<String> STUDENT = Set.of("STUDENT");

  /** Handlers that only a trusted service reaches (scope rules) or that expose no data of a person. */
  private static final Set<String> SERVICE_ONLY = Set.of(
      "AuthoringRequestController", "InferenceController", "ModerationDecisionController",
      "ModerationDemoConsoleController", "GatewayDiagnosticsController", "JwksStatusController");

  /** Route -> code and the roles develop admitted on it. */
  private static final Map<String, Object[]> EXPECTED = Map.ofEntries(
      Map.entry("CourseBudgetController.assignCredits", new Object[] {"llm.budget.write", TEACHER}),
      Map.entry("CourseBudgetController.assignBulkCredits", new Object[] {"llm.budget.write", TEACHER}),
      Map.entry("CourseBudgetController.mine", new Object[] {"llm.my-budget.read", STUDENT}),
      Map.entry("CourseBudgetController.budget", new Object[] {"llm.budget.read", TEACHER}),
      Map.entry("CourseConsumptionController.summary", new Object[] {"llm.budget.read", TEACHER}),
      Map.entry("CourseConsumptionController.students", new Object[] {"llm.budget.read", TEACHER}),
      Map.entry("CourseCreditController.summary", new Object[] {"llm.budget.read", TEACHER}),
      Map.entry("CourseCreditController.history", new Object[] {"llm.budget.read", TEACHER}),
      Map.entry("StudentCreditController.summary", new Object[] {"llm.my-budget.read", STUDENT}),
      Map.entry("StudentCreditController.history", new Object[] {"llm.my-budget.read", STUDENT}),
      Map.entry("IndividualBudgetController.mine", new Object[] {"llm.my-budget.read", STUDENT}),
      Map.entry("IndividualBudgetController.balance", new Object[] {"llm.budget.read", TEACHER}),
      Map.entry("IndividualBudgetController.topUpCredits", new Object[] {"llm.budget.write", TEACHER}),
      Map.entry("AttemptEvaluationController.evaluation", new Object[] {"llm.my-evaluation.read", STUDENT}),
      Map.entry("TeacherEvaluationController.list", new Object[] {"llm.evaluation.read", TEACHER}),
      Map.entry("CourseAgentController.get", new Object[] {"llm.course-agent.read", TEACHER_ACCOUNT}),
      Map.entry("CourseAgentController.put", new Object[] {"llm.course-agent.write", TEACHER_ACCOUNT}),
      Map.entry("PersonalKeyController.list", new Object[] {"llm.personal-key.read", TEACHER_ACCOUNT_WITH_LEGACY}),
      Map.entry("PersonalKeyController.activate", new Object[] {"llm.personal-key.write", TEACHER_ACCOUNT_WITH_LEGACY}),
      Map.entry("PersonalKeyController.deactivate", new Object[] {"llm.personal-key.write", TEACHER_ACCOUNT_WITH_LEGACY}),
      Map.entry("MyKeysConsumptionController.credentials",
          new Object[] {"llm.personal-key.read", TEACHER_ACCOUNT_WITH_LEGACY}),
      Map.entry("MyProviderCredentialController.topUpFunds",
          new Object[] {"llm.personal-key.write", TEACHER_ACCOUNT_WITH_LEGACY}),
      Map.entry("MyProviderCredentialController.list",
          new Object[] {"llm.personal-key.read", TEACHER_ACCOUNT_WITH_LEGACY}),
      Map.entry("ChallengeListController.list", new Object[] {"llm.golden-set.read", TEACHER}),
      Map.entry("EligibleInteractionsController.list", new Object[] {"llm.golden-set.read", TEACHER}),
      Map.entry("EvaluationPromptDraftController.get", new Object[] {"llm.calibrations.read", TEACHER}),
      Map.entry("RubricDetailedPromptController.approve", new Object[] {"llm.rubric.write", TEACHER}),
      Map.entry("OpenAnswerRubricController.list", new Object[] {"llm.rubric.read", TEACHER_WITH_LEGACY}),
      Map.entry("SyntheticGoldenSetController.get", new Object[] {"llm.golden-set.read", TEACHER}),
      Map.entry("RagController.listDocuments", new Object[] {"llm.rag.read", TEACHER_WITH_LEGACY}));

  private static final List<String> ALL_ROLES = List.of("ADMIN", "GESTOR", "PROFESSOR", "STUDENT");

  private PermissionEvaluator evaluator;
  private AuthzProperties properties;

  @BeforeEach
  void setUp() {
    properties = new AuthzProperties();
    properties.setMode(AuthzProperties.Mode.OFF);
    PermissionCache cache = new PermissionCache(
        user -> { throw new IllegalStateException("the permission source is not used while off"); },
        Clock.systemUTC(), properties.getCache());
    evaluator = new PermissionEvaluator(properties, cache, LegacyAuthorization.headerRoles(), new DecisionLogger());
  }

  @AfterEach
  void clearContext() {
    RequestContextHolder.resetRequestAttributes();
    SecurityContextHolder.clearContext();
  }

  @Test
  void everyPersonHandlerDeclaresAPermissionExceptTheServiceOnlyOnes() throws Exception {
    Set<String> missing = new TreeSet<>();
    for (Class<?> type : controllers()) {
      if (SERVICE_ONLY.contains(type.getSimpleName())) {
        continue;
      }
      for (Method method : type.getDeclaredMethods()) {
        if (AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class) != null
            && !method.isAnnotationPresent(RequirePermission.class)) {
          missing.add(type.getSimpleName() + "." + method.getName());
        }
      }
    }
    assertThat(missing).as("handlers without @RequirePermission").isEmpty();
  }

  @Test
  void theLegacyRolesOfEachRouteAreDevelopsAndTheEvaluatorAdmitsThemAlone() throws Exception {
    for (Class<?> type : controllers()) {
      for (Method method : type.getDeclaredMethods()) {
        Object[] expected = EXPECTED.get(type.getSimpleName() + "." + method.getName());
        RequirePermission rp = method.getAnnotation(RequirePermission.class);
        if (expected == null || rp == null) {
          continue;
        }
        String route = type.getSimpleName() + "." + method.getName();
        assertThat(rp.value()).as(route).isEqualTo(expected[0]);
        @SuppressWarnings("unchecked")
        Set<String> roles = (Set<String>) expected[1];
        assertThat(Set.of(rp.legacyRoles())).as(route).isEqualTo(roles);
        for (String role : ALL_ROLES) {
          callWithRole(role);
          var identity = AuthzIdentity.current(properties.getHeaders());
          if (roles.contains(role)) {
            assertThatCode(() -> evaluator.require(identity, rp.value(), rp.legacyRoles()))
                .as(route + " allows " + role).doesNotThrowAnyException();
          } else {
            assertThatThrownBy(() -> evaluator.require(identity, rp.value(), rp.legacyRoles()))
                .as(route + " denies " + role).isInstanceOf(PermissionDeniedException.class);
          }
        }
      }
    }
    Set<String> found = new TreeSet<>();
    for (Class<?> type : controllers()) {
      Arrays.stream(type.getDeclaredMethods()).filter(m -> m.isAnnotationPresent(RequirePermission.class))
          .forEach(m -> found.add(type.getSimpleName() + "." + m.getName()));
    }
    assertThat(found).as("every expected route exists").containsAll(EXPECTED.keySet());
  }

  @Test
  void theOrganizationAdministrationIsHeldByTheAdminCodeAlone() {
    var administration = new PermissionOrganizationAdministration(evaluator, properties);
    for (String role : ALL_ROLES) {
      callWithRole(role);
      assertThat(administration.holds()).as(role).isEqualTo("ADMIN".equals(role));
    }
  }

  @Test
  void aServicePrincipalNeverHoldsTheOrganizationAdministration() {
    var administration = new PermissionOrganizationAdministration(evaluator, properties);
    var token = UsernamePasswordAuthenticationToken.authenticated("practical-challenge-service", null, List.of());
    token.setDetails(new GatewayCallerDetails(UUID.randomUUID().toString(), "req-1", null, Set.of("ADMIN")));
    SecurityContextHolder.getContext().setAuthentication(token);
    var request = new MockHttpServletRequest();
    request.addHeader("X-User-Roles", "ADMIN");
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

    assertThat(administration.holds()).isFalse();
  }

  /** Main controllers, including the ones whose bean is conditional on a property. */
  private static List<Class<?>> controllers() throws Exception {
    var resolver = new PathMatchingResourcePatternResolver();
    var readers = new SimpleMetadataReaderFactory(resolver);
    List<Class<?>> types = new ArrayList<>();
    for (Resource resource : resolver.getResources("classpath*:ar/edu/utn/frc/tup/piv/llm/**/*.class")) {
      if (resource.getURL().getPath().contains("/test-classes/")) {
        continue;
      }
      var metadata = readers.getMetadataReader(resource).getAnnotationMetadata();
      if (metadata.hasAnnotation(RestController.class.getName())) {
        types.add(Class.forName(metadata.getClassName()));
      }
    }
    return types;
  }

  private void callWithRole(String role) {
    UUID user = UUID.randomUUID();
    var request = new MockHttpServletRequest();
    request.addHeader("X-User-Id", user.toString());
    request.addHeader("X-Principal-Type", "user");
    request.addHeader("X-User-Roles", role);
    request.addHeader("X-Request-Id", "req-1");
    request.addHeader("X-Organization-Id", UUID.randomUUID().toString());
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    var token = UsernamePasswordAuthenticationToken.authenticated(user.toString(), null, List.of());
    token.setDetails(new GatewayCallerDetails(user.toString(), "req-1", null, Set.of(role)));
    SecurityContextHolder.getContext().setAuthentication(token);
  }
}
