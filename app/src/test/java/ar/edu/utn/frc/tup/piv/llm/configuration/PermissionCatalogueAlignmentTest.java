package ar.edu.utn.frc.tup.piv.llm.configuration;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

/**
 * Cross-checks every {@code @RequirePermission} in the service against the llm block of the
 * platform catalogue: every code exists, person permissions are organization scoped (a platform
 * code combined with a human role no principal holds is a dead route), every route declares the
 * legacy roles of develop, and all routes of one code share the same role set (one code per
 * distinct develop role set).
 */
class PermissionCatalogueAlignmentTest {

  private static final String PRIVATE_PATH = "${app.api.private-path}";

  /** Codes whose develop role set is ADMIN alone. */
  private static final Set<String> ADMIN_ONLY = Set.of(
      "llm.budget-admin.write", "llm.calibration-admin.read", "llm.calibration-admin.write",
      "llm.catalog.read", "llm.catalog.write", "llm.consumption.read", "llm.consumption.write",
      "llm.course-ai.read", "llm.course-ai.write", "llm.moderation.read", "llm.moderation.write",
      "llm.policy.read", "llm.policy.write", "llm.provider.read", "llm.provider.write",
      "llm.rag-admin.read", "llm.rag-admin.write", "llm.rubric-template.read",
      "llm.rubric-template.write", "llm.skill-admin.write");

  private static Map<String, String> catalogueScopes;
  private static final List<Endpoint> ENDPOINTS = new ArrayList<>();

  /** @param legacyRoles roles of develop declared on the route
   * @param get true for GET handlers */
  record Endpoint(String controller, String method, String path, String code, Set<String> legacyRoles,
      boolean get) {}

  @BeforeAll
  static void load() throws Exception {
    catalogueScopes = new HashMap<>();
    try (InputStream in =
        PermissionCatalogueAlignmentTest.class.getResourceAsStream("/authz/llm-permissions.json")) {
      JsonNode root = new ObjectMapper().readTree(in);
      root.get("permissions").forEach(n -> catalogueScopes.put(n.get("code").asText(), n.get("scope").asText()));
    }
    var scanner = new ClassPathScanningCandidateComponentProvider(false);
    scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
    for (BeanDefinition bd : scanner.findCandidateComponents("ar.edu.utn.frc.tup.piv.llm")) {
      Class<?> type = Class.forName(bd.getBeanClassName());
      RequestMapping base = AnnotatedElementUtils.findMergedAnnotation(type, RequestMapping.class);
      String prefix = base == null || base.path().length == 0 ? "" : base.path()[0];
      for (Method m : type.getDeclaredMethods()) {
        RequirePermission rp = m.getAnnotation(RequirePermission.class);
        if (rp == null) {
          continue;
        }
        RequestMapping rm = AnnotatedElementUtils.findMergedAnnotation(m, RequestMapping.class);
        String sub = rm == null || rm.path().length == 0 ? "" : rm.path()[0];
        boolean get = rm != null && Arrays.asList(rm.method()).contains(RequestMethod.GET);
        ENDPOINTS.add(new Endpoint(type.getSimpleName(), m.getName(), prefix + sub, rp.value(),
            Set.of(rp.legacyRoles()), get));
      }
    }
  }

  @Test
  void everyAnnotatedPermissionExistsInTheCatalogue() {
    assertThat(ENDPOINTS).isNotEmpty();
    Set<String> unknown = new TreeSet<>();
    ENDPOINTS.forEach(e -> {
      if (!catalogueScopes.containsKey(e.code())) {
        unknown.add(e.code() + " @ " + e.controller() + "." + e.method());
      }
    });
    assertThat(unknown).as("codes missing from the catalogue (M2M scopes are not person permissions)").isEmpty();
  }

  @Test
  void m2mCalibrationScopeIsNotUsedAsPersonPermission() {
    assertThat(ENDPOINTS).noneMatch(e -> e.code().equals("llm.calibration.read"));
    assertThat(ENDPOINTS).anyMatch(e -> e.code().equals("llm.calibrations.read"));
  }

  @Test
  void everyPersonRouteUsesAnOrganizationScopedCode() {
    Set<String> platformRoutes = new TreeSet<>();
    ENDPOINTS.stream()
        .filter(e -> !"organization".equals(catalogueScopes.get(e.code())))
        .forEach(e -> platformRoutes.add(e.code() + " @ " + e.controller() + "." + e.method()));
    assertThat(platformRoutes)
        .as("a platform code never matches a role-based legacy fallback or an organization ADMIN")
        .isEmpty();
  }

  @Test
  void everyRouteDeclaresTheLegacyRolesOfDevelopAndEachCodeHasOneRoleSet() {
    Map<String, Set<Set<String>>> roleSetsByCode = new HashMap<>();
    for (Endpoint e : ENDPOINTS) {
      assertThat(e.legacyRoles()).as(e.controller() + "." + e.method()).isNotEmpty();
      roleSetsByCode.computeIfAbsent(e.code(), k -> new TreeSet<>(
          (a, b) -> a.toString().compareTo(b.toString()))).add(e.legacyRoles());
    }
    roleSetsByCode.forEach((code, sets) -> assertThat(sets).as("role sets of " + code).hasSize(1));
  }

  @Test
  void adminOnlyCodesDeclareAdminAlone() {
    for (Endpoint e : ENDPOINTS) {
      if (ADMIN_ONLY.contains(e.code())) {
        assertThat(e.legacyRoles()).as(e.controller() + "." + e.method()).containsExactly("ADMIN");
      } else {
        assertThat(e.legacyRoles()).as(e.controller() + "." + e.method() + " " + e.code())
            .isNotEqualTo(Set.of("ADMIN"));
      }
    }
  }

  @Test
  void globalAdminRoutesUseTheGroupCodes() {
    List<String> globalPrefixes = List.of(
        PRIVATE_PATH + "/admin/consumption", PRIVATE_PATH + "/admin/gateway",
        PRIVATE_PATH + "/admin/providers", PRIVATE_PATH + "/admin/provider-credentials",
        PRIVATE_PATH + "/admin/model-adapters", PRIVATE_PATH + "/admin/secret-store",
        PRIVATE_PATH + "/admin/model-deployments");
    for (Endpoint e : ENDPOINTS) {
      boolean global = globalPrefixes.stream().anyMatch(p -> e.path().startsWith(p))
          || e.path().contains("/admin/moderation/policy/")
          || e.path().contains("/admin/moderation/providers");
      if (global) {
        String expected = e.get() ? ".read" : ".write";
        assertThat(e.code()).as(e.controller() + "." + e.method() + " " + e.path()).endsWith(expected);
        assertThat(ADMIN_ONLY).as(e.code()).contains(e.code());
      }
    }
  }

  @Test
  void theEvaluatorModelReadsAreAdminReadsOfTheCatalogue() {
    for (String suffix : List.of("/evaluator-models", "/evaluator-models/active")) {
      assertThat(ENDPOINTS)
          .filteredOn(e -> e.get() && e.path().endsWith(suffix) && e.path().contains("/admin/evaluator-models"))
          .singleElement()
          .satisfies(e -> assertThat(e.code()).isEqualTo("llm.catalog.read"));
    }
  }

  @Test
  void theCalibrationTargetStaysOnTheTeacherCode() {
    assertThat(ENDPOINTS)
        .filteredOn(e -> e.get() && e.path().endsWith("/evaluator-models/calibration-target"))
        .singleElement()
        .satisfies(e -> {
          assertThat(e.code()).isEqualTo("llm.calibrations.read");
          assertThat(e.legacyRoles()).containsExactlyInAnyOrder(
              "ADMIN", "GESTOR", "PROFESSOR", "PROFESSOR_READ_ONLY", "TEACHER", "DOCENTE");
        });
  }

  @Test
  void theNewAdminCodesGuardAtLeastOneRoute() {
    Set<String> added = Set.of(
        "llm.budget-admin.write", "llm.calibration-admin.read", "llm.calibration-admin.write",
        "llm.course-ai.read", "llm.course-ai.write", "llm.rag-admin.read", "llm.rag-admin.write",
        "llm.rubric-template.read", "llm.rubric-template.write", "llm.skill-admin.write");
    added.forEach(c -> assertThat(ENDPOINTS).as(c).anyMatch(e -> e.code().equals(c)));
  }
}
