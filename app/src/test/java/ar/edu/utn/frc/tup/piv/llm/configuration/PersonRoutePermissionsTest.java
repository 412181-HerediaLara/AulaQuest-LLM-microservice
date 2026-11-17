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
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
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
 * Person routes are decided by their permission code: every handler of the
 * service declares one, except the service-to-service and diagnostic handlers
 * listed here, and the legacy roles of every route are exactly the roles
 * develop gave it. The expected matrix is a fixture with one exact line per
 * annotated route; a new route cannot be added without declaring its develop
 * role rule, and a stale line fails the test too.
 */
class PersonRoutePermissionsTest {

  /** Fixture with the exact develop role rule of every annotated route. */
  private static final String ROLE_MATRIX =
      "/authz/develop-route-roles.tsv";

  /** Every role a person principal can carry in develop. */
  private static final List<String> ALL_ROLES = List.of(
      "ADMIN", "GESTOR", "PROFESSOR", "PROFESSOR_READ_ONLY", "TEACHER", "DOCENTE", "STUDENT");

  /** Handlers that only a trusted service reaches (scope rules) or that expose no data of a person. */
  private static final Set<String> SERVICE_ONLY = Set.of(
      "AssistantStepController", "AuthoringRequestController", "InferenceController", "ModerationDecisionController",
      "ModerationDemoConsoleController", "GatewayDiagnosticsController", "JwksStatusController",
      // B8 candidate: technical callers only; MarketChannelAuthorization denies every person,
      // proven per route by MarketCreditChannelControllerTest.everyRouteRejectsPeopleAndDelegatedUsersBeforeTheService.
      "MarketCreditChannelController",
      // B8 operation 8: same MarketChannelAuthorization, proven by
      // MarketReplenishmentChannelControllerTest.thePoolAuthorityAnEmptyAuthorityOrAHumanCallerNeverReplenish.
      "MarketReplenishmentChannelController");

  /** Single handlers that only a trusted service reaches: the starter skips
   * {@code @RequirePermission} for service principals, so they carry none. */
  private static final Set<String> SERVICE_ONLY_ROUTES = Set.of(
      "AttemptEvaluationController.evaluation", "EvaluationAppealController.appeal",
      "GatewayUsageController.usage", "GatewayUsageController.calls",
      "TutorInteractionController.create");

  /** Person routes authorized in code because they accept any of several permission codes, which
   * {@code @RequirePermission} (one code per handler) cannot express: the help chat accepts any of
   * llm.help-{student,professor,gestor,admin}.read and HelpAudienceResolver denies with 403 otherwise. */
  private static final Set<String> SELF_AUTHORIZED_ROUTES = Set.of(
      "HelpChatController.chat", "HelpChatController.closeSession",
      "HelpFeatureController.index", "HelpFeatureController.detail",
      "HelpStepImageController.content");

  /** Route -> code and the roles develop admitted on it. */
  private static final Map<String, Expected> EXPECTED = new HashMap<>();

  private PermissionEvaluator evaluator;
  private AuthzProperties properties;

  /** @param code permission code declared on the route
   * @param roles exact role set develop admitted */
  private record Expected(String code, Set<String> roles) { }

  @BeforeAll
  static void loadRoleMatrix() throws IOException {
    try (InputStream input = PersonRoutePermissionsTest.class.getResourceAsStream(ROLE_MATRIX)) {
      assertThat(input).as("role matrix " + ROLE_MATRIX).isNotNull();
      BufferedReader reader =
          new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8));
      String line;
      int number = 0;
      while ((line = reader.readLine()) != null) {
        number++;
        if (line.isBlank() || line.startsWith("#")) {
          continue;
        }
        String[] columns = line.split("\t", -1);
        assertThat(columns).as("line " + number + " of the role matrix").hasSize(3);
        Set<String> roles = Arrays.stream(columns[2].split(","))
            .map(String::trim)
            .filter(role -> !role.isEmpty())
            .collect(Collectors.toCollection(LinkedHashSet::new));
        Expected previous =
            EXPECTED.put(columns[0], new Expected(columns[1], Set.copyOf(roles)));
        assertThat(previous).as("duplicate route " + columns[0]).isNull();
      }
    }
    assertThat(EXPECTED).as("role matrix routes").isNotEmpty();
  }

  @BeforeEach
  void setUp() {
    properties = new AuthzProperties();
    properties.setMode(AuthzProperties.Mode.OFF);
    PermissionCache cache = new PermissionCache(
        user -> { throw new IllegalStateException("the permission source is not used while off"); },
        Clock.systemUTC(), properties.getCache());
    evaluator = new PermissionEvaluator(properties, cache, LegacyAuthorization.headerRoles(),
        new DecisionLogger());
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
        String route = type.getSimpleName() + "." + method.getName();
        if (AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class) != null
            && !method.isAnnotationPresent(RequirePermission.class)
            && !SERVICE_ONLY_ROUTES.contains(route)
            && !SELF_AUTHORIZED_ROUTES.contains(route)) {
          missing.add(route);
        }
      }
    }
    assertThat(missing).as("handlers without @RequirePermission").isEmpty();
  }

  @Test
  void serviceOnlyRoutesCarryNoPersonPermission() throws Exception {
    Set<String> found = new TreeSet<>();
    for (Class<?> type : controllers()) {
      for (Method method : type.getDeclaredMethods()) {
        String route = type.getSimpleName() + "." + method.getName();
        if (SERVICE_ONLY_ROUTES.contains(route)) {
          found.add(route);
          assertThat(method.isAnnotationPresent(RequirePermission.class))
              .as(route + " is reached by a service token, the person permission is inert")
              .isFalse();
        }
      }
    }
    assertThat(found).as("every service-only route exists")
        .containsExactlyInAnyOrderElementsOf(SERVICE_ONLY_ROUTES);
  }

  @Test
  void everyAnnotatedRouteHasAnExactDevelopRoleExpectation() throws Exception {
    Set<String> found = new TreeSet<>();
    for (Class<?> type : controllers()) {
      for (Method method : type.getDeclaredMethods()) {
        RequirePermission annotation = method.getAnnotation(RequirePermission.class);
        if (annotation == null) {
          continue;
        }
        String route = type.getSimpleName() + "." + method.getName();
        found.add(route);
        Expected expected = EXPECTED.get(route);
        assertThat(expected)
            .as(route + " must declare its develop role rule in " + ROLE_MATRIX)
            .isNotNull();
        assertThat(annotation.value()).as(route + " permission code").isEqualTo(expected.code());
        assertThat(Set.of(annotation.legacyRoles())).as(route + " legacy roles")
            .isEqualTo(expected.roles());
        for (String role : ALL_ROLES) {
          callWithRole(role);
          var identity = AuthzIdentity.current(properties.getHeaders());
          if (expected.roles().contains(role)) {
            assertThatCode(() ->
                evaluator.require(identity, annotation.value(), annotation.legacyRoles()))
                .as(route + " allows " + role).doesNotThrowAnyException();
          } else {
            assertThatThrownBy(() ->
                evaluator.require(identity, annotation.value(), annotation.legacyRoles()))
                .as(route + " denies " + role).isInstanceOf(PermissionDeniedException.class);
          }
        }
      }
    }
    assertThat(found).as("every route of the role matrix exists")
        .containsExactlyInAnyOrderElementsOf(EXPECTED.keySet());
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
    var token = UsernamePasswordAuthenticationToken.authenticated(
        "practical-challenge-service", null, List.of());
    token.setDetails(
        new GatewayCallerDetails(UUID.randomUUID().toString(), "req-1", null, Set.of("ADMIN")));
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
