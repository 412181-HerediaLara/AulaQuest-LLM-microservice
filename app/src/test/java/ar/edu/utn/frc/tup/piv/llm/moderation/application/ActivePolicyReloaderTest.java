package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyVersion;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ReloadableSeverityClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityThresholds;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** MOD-H10a CA2/CA5: cada instancia toma la versión activa de la base; sin ella rige el yml. */
class ActivePolicyReloaderTest {

  private static final ClassificationResult OMNI_070 =
      new ClassificationResult(0.70, true, "OFFENSIVE", "omni");

  private final AtomicReference<Optional<PolicyVersion>> active =
      new AtomicReference<>(Optional.empty());
  private final ReloadableSeverityClassifier policy =
      new ReloadableSeverityClassifier(
          new SeverityClassifier(Map.of("omni", new SeverityThresholds(0.5, 0.9))));
  private final ActivePolicyReloader reloader = new ActivePolicyReloader(active::get, policy);

  private static PolicyVersion version(long number, double alta) {
    return new PolicyVersion(number, Map.of("omni", new SeverityThresholds(0.5, alta)), null);
  }

  private ModerationSeverity severity() {
    return policy.assess(OMNI_070).severity();
  }

  @Test
  void keepsTheInitialPolicyWhileNothingWasActivated() {
    assertThat(reloader.refresh()).isFalse();
    assertThat(severity()).isEqualTo(ModerationSeverity.MEDIA);
  }

  @Test
  void takesTheActiveVersionAndIgnoresItWhileItDoesNotChange() {
    active.set(Optional.of(version(1, 0.6)));

    assertThat(reloader.refresh()).isTrue();
    assertThat(severity()).isEqualTo(ModerationSeverity.ALTA);
    assertThat(reloader.refresh()).isFalse();
  }

  @Test
  void rollingBackToALowerVersionIsAlsoTaken() {
    active.set(Optional.of(version(2, 0.6)));
    reloader.refresh();

    active.set(Optional.of(version(1, 0.9)));

    assertThat(reloader.refresh()).isTrue();
    assertThat(severity()).isEqualTo(ModerationSeverity.MEDIA);
  }

  @Test
  void aFailingDatabaseKeepsTheCurrentPolicy() {
    active.set(Optional.of(version(1, 0.6)));
    reloader.refresh();
    var failing = new ActivePolicyReloader(() -> {
      throw new IllegalStateException("db caída");
    }, policy);

    assertThat(failing.refresh()).isFalse();
    assertThat(severity()).isEqualTo(ModerationSeverity.ALTA);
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
