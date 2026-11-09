package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyVersion;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ReloadableSeverityClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityThresholds;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** MOD-H10a CA2/CA5: cada instancia toma la versión activa de cada organización; sin ella rige el yml. */
class ActivePolicyReloaderTest {

  private static final ClassificationResult OMNI_070 =
      new ClassificationResult(0.70, true, "OFFENSIVE", "omni");
  private static final UUID ORG_A = UUID.randomUUID();
  private static final UUID ORG_B = UUID.randomUUID();

  private final AtomicReference<Map<UUID, PolicyVersion>> active = new AtomicReference<>(Map.of());
  private final AtomicReference<UUID> caller = new AtomicReference<>(ORG_A);
  private final ReloadableSeverityClassifier policy =
      new ReloadableSeverityClassifier(
          new SeverityClassifier(Map.of("omni", new SeverityThresholds(0.5, 0.9))),
          () -> Optional.ofNullable(caller.get()));
  private final ActivePolicyReloader reloader = new ActivePolicyReloader(active::get, policy);

  private static PolicyVersion version(long number, double alta) {
    return new PolicyVersion(number, Map.of("omni", new SeverityThresholds(0.5, alta)), null);
  }

  private ModerationSeverity severityFor(UUID organization) {
    caller.set(organization);
    return policy.assess(OMNI_070).severity();
  }

  @Test
  void keepsTheInitialPolicyWhileNothingWasActivated() {
    assertThat(reloader.refresh()).isFalse();
    assertThat(severityFor(ORG_A)).isEqualTo(ModerationSeverity.MEDIA);
  }

  @Test
  void takesTheActiveVersionAndIgnoresItWhileItDoesNotChange() {
    active.set(Map.of(ORG_A, version(1, 0.6)));

    assertThat(reloader.refresh()).isTrue();
    assertThat(severityFor(ORG_A)).isEqualTo(ModerationSeverity.ALTA);
    assertThat(reloader.refresh()).isFalse();
  }

  @Test
  void aPolicyActivatedByOneOrganizationDoesNotRuleTheOther() {
    active.set(Map.of(ORG_A, version(1, 0.6)));
    reloader.refresh();

    assertThat(severityFor(ORG_A)).isEqualTo(ModerationSeverity.ALTA);
    assertThat(severityFor(ORG_B)).isEqualTo(ModerationSeverity.MEDIA);
    assertThat(severityFor(null)).isEqualTo(ModerationSeverity.MEDIA);
  }

  @Test
  void eachOrganizationKeepsItsOwnVersionNumber() {
    active.set(Map.of(ORG_A, version(1, 0.6), ORG_B, version(1, 0.65)));

    assertThat(reloader.refresh()).isTrue();
    assertThat(severityFor(ORG_A)).isEqualTo(ModerationSeverity.ALTA);
    assertThat(severityFor(ORG_B)).isEqualTo(ModerationSeverity.ALTA);
    active.set(Map.of(ORG_A, version(1, 0.6), ORG_B, version(2, 0.95)));
    assertThat(reloader.refresh()).isTrue();
    assertThat(severityFor(ORG_A)).isEqualTo(ModerationSeverity.ALTA);
    assertThat(severityFor(ORG_B)).isEqualTo(ModerationSeverity.MEDIA);
  }

  @Test
  void rollingBackToALowerVersionIsAlsoTaken() {
    active.set(Map.of(ORG_A, version(2, 0.6)));
    reloader.refresh();

    active.set(Map.of(ORG_A, version(1, 0.9)));

    assertThat(reloader.refresh()).isTrue();
    assertThat(severityFor(ORG_A)).isEqualTo(ModerationSeverity.MEDIA);
  }

  @Test
  void anOrganizationWithoutAnActivePolicyAnymoreFallsBackToTheYml() {
    active.set(Map.of(ORG_A, version(1, 0.6), ORG_B, version(1, 0.6)));
    reloader.refresh();

    active.set(Map.of(ORG_B, version(1, 0.6)));

    assertThat(reloader.refresh()).isTrue();
    assertThat(severityFor(ORG_A)).isEqualTo(ModerationSeverity.MEDIA);
    assertThat(severityFor(ORG_B)).isEqualTo(ModerationSeverity.ALTA);
    assertThat(reloader.refresh()).isFalse();
    active.set(Map.of(ORG_A, version(1, 0.6), ORG_B, version(1, 0.6)));
    assertThat(reloader.refresh()).isTrue();
    assertThat(severityFor(ORG_A)).isEqualTo(ModerationSeverity.ALTA);
  }

  @Test
  void aFailingDatabaseKeepsTheCurrentPolicy() {
    active.set(Map.of(ORG_A, version(1, 0.6)));
    reloader.refresh();
    var failing = new ActivePolicyReloader(() -> {
      throw new IllegalStateException("db caída");
    }, policy);

    assertThat(failing.refresh()).isFalse();
    assertThat(severityFor(ORG_A)).isEqualTo(ModerationSeverity.ALTA);
  }

  @Test
  void rejectsMissingDependenciesAndVersionsBelowOne() {
    assertThatThrownBy(() -> new ActivePolicyReloader(null, policy))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ActivePolicyReloader(active::get, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new PolicyVersion(0, Map.of(), Map.of()))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
