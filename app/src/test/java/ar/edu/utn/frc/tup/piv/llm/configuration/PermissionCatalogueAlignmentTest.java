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
import org.springframework.web.bind.annotation.RestController;

/**
 * Cross-checks every {@code @RequirePermission} in the service against the llm block of the
 * platform catalogue and against the per-role permission packs, so the person-permission names
 * (plural {@code llm.calibrations.read}) never drift back to the M2M scope names and the global
 * {@code /admin/**} routes stay on platform-level permissions.
 */
class PermissionCatalogueAlignmentTest {

  private static final String PRIVATE_PATH = "${app.api.private-path}";

  /** Platform-level permissions guarding global (non-organizational) admin routes. */
  private static final Set<String> PLATFORM =
      Set.of(
          "llm.catalog.read", "llm.catalog.write", "llm.consumption.read",
          "llm.consumption.write", "llm.policy.read", "llm.policy.write",
          "llm.provider.read", "llm.provider.write");

  /** Role packs of paquetes-base.yml (llm.* subset). */
  private static final Map<String, Set<String>> ROLE_PACKS = Map.of(
      "STUDENT", Set.of(
          "llm.budget.read", "llm.conversation.read", "llm.conversation.write",
          "llm.evaluation.appeal", "llm.evaluation.read", "llm.rag.read"),
      "MANAGER", Set.of(
          "llm.budget.read", "llm.calibrations.read", "llm.evaluation.read",
          "llm.golden-set.read", "llm.moderation.read", "llm.rag.read", "llm.rubric.read",
          "llm.skill.read"),
      "PROFESSOR", orgAdminPack(),
      "ORG_ADMIN", orgAdminPack(),
      "PLATFORM_ADMIN", PLATFORM);

  private static Set<String> orgAdminPack() {
    return Set.of(
        "llm.budget.read", "llm.budget.write", "llm.calibration.write", "llm.calibrations.read",
        "llm.conversation.read", "llm.conversation.write", "llm.evaluation.read",
        "llm.evaluation.write", "llm.generation.read", "llm.generation.write",
        "llm.golden-set.read", "llm.golden-set.write", "llm.moderation.read",
        "llm.moderation.write", "llm.provider-credential.read", "llm.provider-credential.write",
        "llm.rag.read", "llm.rag.write", "llm.rubric.read", "llm.rubric.write",
        "llm.skill.read", "llm.skill.write");
  }

  private static Map<String, String> catalogueScopes;
  private static final List<Endpoint> ENDPOINTS = new ArrayList<>();

  record Endpoint(String controller, String method, String path, String code) {}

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
        ENDPOINTS.add(new Endpoint(type.getSimpleName(), m.getName(), prefix + sub, rp.value()));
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
  void globalAdminRoutesUsePlatformPermissionsAndOrganizationalRoutesDoNot() {
    List<String> globalPrefixes = List.of(
        PRIVATE_PATH + "/admin/consumption", PRIVATE_PATH + "/admin/gateway",
        PRIVATE_PATH + "/admin/providers", PRIVATE_PATH + "/admin/provider-credentials",
        PRIVATE_PATH + "/admin/evaluator-models", PRIVATE_PATH + "/admin/model-adapters",
        PRIVATE_PATH + "/admin/secret-store", PRIVATE_PATH + "/admin/model-deployments");
    for (Endpoint e : ENDPOINTS) {
      boolean global = globalPrefixes.stream().anyMatch(p -> e.path().startsWith(p))
          || e.path().contains("/admin/moderation/policy/")
          || e.path().contains("/admin/moderation/providers");
      if (global) {
        assertThat(PLATFORM).as("%s.%s %s", e.controller(), e.method(), e.path()).contains(e.code());
      } else {
        assertThat(PLATFORM).as("%s.%s %s", e.controller(), e.method(), e.path()).doesNotContain(e.code());
      }
    }
  }

  @Test
  void platformCodesAreCataloguedAsPlatformScope() {
    PLATFORM.forEach(c -> assertThat(catalogueScopes.get(c)).as(c).isEqualTo("platform"));
    ROLE_PACKS.get("ORG_ADMIN").forEach(c -> assertThat(catalogueScopes.get(c)).as(c).isEqualTo("organization"));
  }

  @Test
  void permissionMatrixPerRole() {
    Map<String, Integer> reachable = new HashMap<>();
    ROLE_PACKS.forEach((role, pack) ->
        reachable.put(role, (int) ENDPOINTS.stream().filter(e -> pack.contains(e.code())).count()));
    // Students only reach read endpoints they own; they never get write/admin permissions.
    assertThat(ENDPOINTS.stream()
        .filter(e -> ROLE_PACKS.get("STUDENT").contains(e.code()))
        .map(Endpoint::code).distinct().toList())
        .allMatch(c -> Arrays.asList("read", "appeal", "write").contains(c.substring(c.lastIndexOf('.') + 1)));
    assertThat(ROLE_PACKS.get("STUDENT")).doesNotContain("llm.budget.write", "llm.rag.write", "llm.skill.write");
    // Managers are read-only.
    assertThat(ROLE_PACKS.get("MANAGER")).allMatch(c -> c.endsWith(".read") || c.endsWith(".calibrations.read"));
    // Organization roles never hold platform permissions, platform admin holds only those.
    for (String role : List.of("STUDENT", "MANAGER", "PROFESSOR", "ORG_ADMIN")) {
      assertThat(ROLE_PACKS.get(role)).as(role).doesNotContainAnyElementsOf(PLATFORM);
    }
    assertThat(ROLE_PACKS.get("PLATFORM_ADMIN")).containsExactlyInAnyOrderElementsOf(PLATFORM);
    // Every platform permission guards at least one route, and every pack code is catalogued.
    PLATFORM.forEach(c -> assertThat(ENDPOINTS).as(c).anyMatch(e -> e.code().equals(c)).as(c).isNotNull());
    ROLE_PACKS.values().forEach(p -> assertThat(catalogueScopes.keySet()).containsAll(p));
    assertThat(reachable.get("PLATFORM_ADMIN")).isPositive();
    assertThat(reachable.get("ORG_ADMIN")).isGreaterThan(reachable.get("STUDENT"));
  }
}
