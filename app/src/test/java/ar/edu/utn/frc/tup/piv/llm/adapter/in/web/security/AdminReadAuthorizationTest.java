package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.p4.authz.AuthzProperties;
import ar.edu.utn.frc.tup.p4.authz.DecisionLogger;
import ar.edu.utn.frc.tup.p4.authz.LegacyAuthorization;
import ar.edu.utn.frc.tup.p4.authz.PermissionCache;
import ar.edu.utn.frc.tup.p4.authz.PermissionDeniedException;
import ar.edu.utn.frc.tup.p4.authz.PermissionEvaluator;
import ar.edu.utn.frc.tup.p4.authz.PermissionSnapshot;
import java.time.Clock;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Permission matrix of the global AI admin groups: the read code reads, the write code also
 * reads (platform accounts), neither is 403, and writes need the write code alone. */
class AdminReadAuthorizationTest {
  private final UUID reader = UUID.randomUUID();
  private final UUID writer = UUID.randomUUID();
  private final UUID nobody = UUID.randomUUID();
  private final UUID organization = UUID.randomUUID();

  private AdminReadAuthorization authorization;
  private Map<UUID, Set<String>> held;

  @BeforeEach
  void setUp() {
    AuthzProperties properties = new AuthzProperties();
    properties.setMode(AuthzProperties.Mode.ON);
    held = Map.of(
        reader, Set.of("llm.consumption.read", "llm.provider.read", "llm.catalog.read", "llm.policy.read"),
        writer, Set.of("llm.consumption.write", "llm.provider.write", "llm.catalog.write", "llm.policy.write"),
        nobody, Set.of("llm.budget.read", "llm.rag.read"));
    PermissionCache cache = new PermissionCache(
        user -> new PermissionSnapshot(user, user.equals(writer) ? null : organization, 1L, held.get(user)),
        Clock.systemUTC(), properties.getCache());
    var evaluator = new PermissionEvaluator(
        properties, cache, LegacyAuthorization.headerRoles(), new DecisionLogger());
    authorization = new AdminReadAuthorization(evaluator, properties);
  }

  @AfterEach
  void clearRequest() {
    RequestContextHolder.resetRequestAttributes();
  }

  private void callAs(UUID user, boolean platformAccount) {
    var request = new MockHttpServletRequest();
    request.addHeader("X-User-Id", user.toString());
    request.addHeader("X-Principal-Type", "user");
    request.addHeader("X-Request-Id", "req-1");
    if (!platformAccount) {
      request.addHeader("X-Organization-Id", organization.toString());
    }
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
  }

  @ParameterizedTest
  @EnumSource(AdminGroup.class)
  void aReadHolderPassesTheRead(AdminGroup group) {
    callAs(reader, false);

    assertThatCode(() -> authorization.requireReadOrWrite(group)).doesNotThrowAnyException();
  }

  @ParameterizedTest
  @EnumSource(AdminGroup.class)
  void aWriteOnlyHolderPassesTheRead(AdminGroup group) {
    callAs(writer, true);

    assertThatCode(() -> authorization.requireReadOrWrite(group)).doesNotThrowAnyException();
  }

  @ParameterizedTest
  @EnumSource(AdminGroup.class)
  void holdingNeitherIsDenied(AdminGroup group) {
    callAs(nobody, false);

    assertThatThrownBy(() -> authorization.requireReadOrWrite(group))
        .isInstanceOf(PermissionDeniedException.class);
  }

  @Test
  void aWriteCodeOfAnotherGroupDoesNotGrantTheRead() {
    held = Map.of(writer, Set.of("llm.provider.write"));
    callAs(writer, true);

    assertThatCode(() -> authorization.requireReadOrWrite(AdminGroup.PROVIDER)).doesNotThrowAnyException();
    assertThatThrownBy(() -> authorization.requireReadOrWrite(AdminGroup.CONSUMPTION))
        .isInstanceOf(PermissionDeniedException.class);
  }

  @Test
  void aCallerWithoutIdentityIsDenied() {
    assertThatThrownBy(() -> authorization.requireReadOrWrite(AdminGroup.POLICY))
        .isInstanceOf(PermissionDeniedException.class);
  }

  @ParameterizedTest
  @EnumSource(AdminGroup.class)
  void theAspectGuardsAnnotatedReadsThroughTheProxy(AdminGroup group) {
    Probe proxy = proxy();
    Supplier<String> call = switch (group) {
      case CONSUMPTION -> proxy::readConsumption;
      case PROVIDER -> proxy::readProvider;
      case CATALOG -> proxy::readCatalog;
      case POLICY -> proxy::readPolicy;
    };

    callAs(writer, true);
    assertThat(call.get()).isEqualTo("ok");
    callAs(reader, false);
    assertThat(call.get()).isEqualTo("ok");
    callAs(nobody, false);
    assertThatThrownBy(() -> call.get()).isInstanceOf(PermissionDeniedException.class);
  }

  private Probe proxy() {
    var factory = new AspectJProxyFactory(new Probe());
    factory.addAspect(new AdminReadAspect(authorization));
    return factory.getProxy();
  }

  /** Stand-in controller: one handler per group is enough, the aspect reads the annotation. */
  static class Probe {
    @RequireReadOrWrite(AdminGroup.CONSUMPTION)
    public String readConsumption() {
      return "ok";
    }

    @RequireReadOrWrite(AdminGroup.PROVIDER)
    public String readProvider() {
      return "ok";
    }

    @RequireReadOrWrite(AdminGroup.CATALOG)
    public String readCatalog() {
      return "ok";
    }

    @RequireReadOrWrite(AdminGroup.POLICY)
    public String readPolicy() {
      return "ok";
    }
  }
}
