package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.p4.authz.AuthzProperties;
import ar.edu.utn.frc.tup.p4.authz.DecisionLogger;
import ar.edu.utn.frc.tup.p4.authz.LegacyAuthorization;
import ar.edu.utn.frc.tup.p4.authz.PermissionCache;
import ar.edu.utn.frc.tup.p4.authz.PermissionDeniedException;
import ar.edu.utn.frc.tup.p4.authz.PermissionEvaluator;
import ar.edu.utn.frc.tup.p4.authz.PermissionSnapshot;
import ar.edu.utn.frc.tup.p4.authz.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import java.time.Clock;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The delegated learner is checked against Users even with the mode off:
 * the starter decides it fail-closed, whatever {@code AUTHZ_MODE} says. */
class DelegatedLearnerPermissionTest {
  private final UUID learner = UUID.randomUUID();
  private final UUID organization = UUID.randomUUID();
  private final CallerIdentity caller = new CallerIdentity("practice-service", learner, "r", "t");

  @Test
  void theLearnerWithTheCodeInTheRowOrganizationPasses() {
    var permission = permissionFor(Map.of(learner, Set.of("llm.my-evaluation.read")));

    assertThatCode(() -> permission.require(caller, organization, "llm.my-evaluation.read"))
        .doesNotThrowAnyException();
  }

  @Test
  void aLearnerWithoutTheCodeIsDenied() {
    var permission = permissionFor(Map.of(learner, Set.of("llm.my-evaluation.read")));

    assertThatThrownBy(() -> permission.require(caller, organization, "llm.evaluation.appeal"))
        .isInstanceOf(PermissionDeniedException.class);
  }

  @Test
  void aRowOfAnotherOrganizationIsDenied() {
    var permission = permissionFor(Map.of(learner, Set.of("llm.my-evaluation.read")));

    assertThatThrownBy(() -> permission.require(caller, UUID.randomUUID(), "llm.my-evaluation.read"))
        .isInstanceOf(ResourceNotFoundException.class);
  }

  @Test
  void aRowWithoutOrganizationIsDenied() {
    var permission = permissionFor(Map.of(learner, Set.of("llm.my-evaluation.read")));

    assertThatThrownBy(() -> permission.require(caller, null, "llm.my-evaluation.read"))
        .isInstanceOf(PermissionDeniedException.class);
  }

  @Test
  void anUnreachableUsersServiceDenies() {
    var permission = permissionFor(Map.of());

    assertThatThrownBy(() -> permission.require(caller, organization, "llm.my-evaluation.read"))
        .isInstanceOf(PermissionDeniedException.class);
  }

  @Test
  void aCallWithoutADelegatedLearnerIsDenied() {
    var permission = permissionFor(Map.of(learner, Set.of("llm.my-evaluation.read")));
    var withoutLearner = new CallerIdentity("practice-service", null, "r", "t");

    assertThatThrownBy(() -> permission.require(withoutLearner, organization, "llm.my-evaluation.read"))
        .isInstanceOf(PermissionDeniedException.class);
  }

  private DelegatedLearnerPermission permissionFor(Map<UUID, Set<String>> granted) {
    var properties = new AuthzProperties();
    properties.setMode(AuthzProperties.Mode.OFF);
    var cache = new PermissionCache(
        user -> {
          Set<String> codes = granted.get(user);
          if (codes == null) {
            throw new IllegalStateException("Users is unreachable");
          }
          return new PermissionSnapshot(user, organization, 1L, codes);
        },
        Clock.systemUTC(), properties.getCache());
    var evaluator = new PermissionEvaluator(
        properties, cache, LegacyAuthorization.headerRoles(), new DecisionLogger());
    return new DelegatedLearnerPermission(evaluator, properties);
  }
}
