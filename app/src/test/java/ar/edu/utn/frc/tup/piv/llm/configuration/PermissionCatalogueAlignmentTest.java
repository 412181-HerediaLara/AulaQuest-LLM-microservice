package ar.edu.utn.frc.tup.piv.llm.configuration;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.RequireReadOrWrite;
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
 * platform catalogue and against the per-role permission packs, so the person-permission names
 * (plural {@code llm.calibrations.read}) never drift back to the M2M scope names. The global
 * {@code /admin/**} routes are written with platform-scoped {@code *.write} codes and read with the
 * organization-scoped {@code *.read} codes (a writer also reads, see {@code RequireReadOrWrite}).
 */
class PermissionCatalogueAlignmentTest {

  private static final String PRIVATE_PATH = "${app.api.private-path}";

  /** Platform-level permissions guarding the writes of the global admin routes. */
  private static final Set<String> PLATFORM =
      Set.of("llm.catalog.write", "llm.consumption.write", "llm.policy.write", "llm.provider.write");

  /** Organization-level read permissions of the global admin routes (org admins read with these). */
  private static final Set<String> GLOBAL_READS =
      Set.of("llm.catalog.read", "llm.consumption.read", "llm.policy.read", "llm.provider.read");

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
      "ORG_ADMIN", orgAdminWithGlobalReads(),
      "PLATFORM_ADMIN", PLATFORM);

  private static Set<String> orgAdminWithGlobalReads() {
    Set<String> pack = new TreeSet<>(orgAdminPack());
    pack.addAll(GLOBAL_READS);
    return pack;
  }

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
  /** Evaluator-model reads that the calibration pages call. */
  private static final List<String> CALIBRATION_READ_PATHS = List.of(
      "/evaluator-models", "/evaluator-models/active", "/evaluator-models/calibration-target");

  /** @param readOrWrite true when the endpoint accepts the group's read or write code
   * @param get true for GET handlers */
  record Endpoint(String controller, String method, String path, String code, boolean readOrWrite, boolean get) {}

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
        RequireReadOrWrite any = m.getAnnotation(RequireReadOrWrite.class);
        if (rp == null && any == null) {
          continue;
        }
        RequestMapping rm = AnnotatedElementUtils.findMergedAnnotation(m, RequestMapping.class);
        String sub = rm == null || rm.path().length == 0 ? "" : rm.path()[0];
        String code = rp != null ? rp.value() : any.value().readCode();
        boolean get = rm != null && Arrays.asList(rm.method()).contains(RequestMethod.GET);
        ENDPOINTS.add(new Endpoint(type.getSimpleName(), m.getName(), prefix + sub, code, any != null, get));
        if (any != null) {
          ENDPOINTS.add(new Endpoint(type.getSimpleName(), m.getName(), prefix + sub,
              any.value().writeCode(), true, get));
        }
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
  void globalAdminRoutesUseTheGroupCodesAndOrganizationalRoutesDoNot() {
    List<String> globalPrefixes = List.of(
        PRIVATE_PATH + "/admin/consumption", PRIVATE_PATH + "/admin/gateway",
        PRIVATE_PATH + "/admin/providers", PRIVATE_PATH + "/admin/provider-credentials",
        PRIVATE_PATH + "/admin/evaluator-models", PRIVATE_PATH + "/admin/model-adapters",
        PRIVATE_PATH + "/admin/secret-store", PRIVATE_PATH + "/admin/model-deployments");
    for (Endpoint e : ENDPOINTS) {
      // The calibration pages read the evaluator models (list, active, calibration target) with
      // the calibration read code, so they follow the organizational rule despite living under
      // /admin/evaluator-models.
      boolean calibrationRead = e.get() && CALIBRATION_READ_PATHS.stream().anyMatch(e.path()::endsWith);
      boolean global = !calibrationRead
          && (globalPrefixes.stream().anyMatch(p -> e.path().startsWith(p))
              || e.path().contains("/admin/moderation/policy/")
              || e.path().contains("/admin/moderation/providers"));
      String where = e.controller() + "." + e.method() + " " + e.path();
      if (global) {
        // Reads accept read-or-write; writes require the platform write code alone.
        assertThat(e.get()).as("%s must be a GET to accept read-or-write", where).isEqualTo(e.readOrWrite());
        if (e.readOrWrite()) {
          assertThat(GLOBAL_READS.contains(e.code()) || PLATFORM.contains(e.code())).as(where).isTrue();
        } else {
          assertThat(PLATFORM).as(where).contains(e.code());
        }
      } else {
        assertThat(PLATFORM).as(where).doesNotContain(e.code());
        assertThat(GLOBAL_READS).as(where).doesNotContain(e.code());
      }
    }
  }

  @Test
  void theEvaluatorModelReadsOfTheCalibrationPagesUseTheCalibrationCode() {
    for (String suffix : CALIBRATION_READ_PATHS) {
      assertThat(ENDPOINTS)
          .filteredOn(e -> e.get() && e.path().endsWith(suffix) && e.path().contains("/admin/evaluator-models"))
          .singleElement()
          .satisfies(e -> {
            assertThat(e.code()).isEqualTo("llm.calibrations.read");
            assertThat(e.readOrWrite()).isFalse();
          });
    }
  }

  @Test
  void theCalibrationTargetIsReadWithTheCalibrationCode() {
    assertThat(ENDPOINTS)
        .filteredOn(e -> e.path().endsWith("/evaluator-models/calibration-target"))
        .singleElement()
        .satisfies(e -> {
          assertThat(e.code()).isEqualTo("llm.calibrations.read");
          assertThat(e.readOrWrite()).isFalse();
        });
    assertThat(ROLE_PACKS.get("MANAGER")).contains("llm.calibrations.read");
    assertThat(ROLE_PACKS.get("PROFESSOR")).contains("llm.calibrations.read");
    assertThat(ROLE_PACKS.get("ORG_ADMIN")).contains("llm.calibrations.read");
    assertThat(ROLE_PACKS.get("STUDENT")).doesNotContain("llm.calibrations.read");
  }

  @Test
  void platformCodesAreCataloguedAsPlatformScope() {
    PLATFORM.forEach(c -> assertThat(catalogueScopes.get(c)).as(c).isEqualTo("platform"));
    GLOBAL_READS.forEach(c -> assertThat(catalogueScopes.get(c)).as(c).isEqualTo("organization"));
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
    PLATFORM.forEach(c -> assertThat(ENDPOINTS).as(c).anyMatch(e -> e.code().equals(c)));
    GLOBAL_READS.forEach(c -> assertThat(ENDPOINTS).as(c).anyMatch(e -> e.code().equals(c) && e.readOrWrite()));
    ROLE_PACKS.values().forEach(p -> assertThat(catalogueScopes.keySet()).containsAll(p));
    assertThat(reachable.get("PLATFORM_ADMIN")).isPositive();
    assertThat(reachable.get("ORG_ADMIN")).isGreaterThan(reachable.get("STUDENT"));
  }
}
