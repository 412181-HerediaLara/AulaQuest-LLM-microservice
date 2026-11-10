package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** MOD-H10a CA2: cambiar la política vigente alcanza a todos sin reiniciar. */
class ReloadableSeverityClassifierTest {

  private static final ClassificationResult OMNI_070 =
      new ClassificationResult(0.70, true, "OFFENSIVE", "omni");

  private static SeverityClassifier byScore(double media, double alta) {
    return new SeverityClassifier(Map.of("omni", new SeverityThresholds(media, alta)));
  }

  @Test
  void startsWithTheInitialPolicy() {
    var policy = new ReloadableSeverityClassifier(byScore(0.5, 0.9));

    assertThat(policy.assess(OMNI_070).severity()).isEqualTo(ModerationSeverity.MEDIA);
    assertThat(policy.thresholdsFor("omni")).isEqualTo(new SeverityThresholds(0.5, 0.9));
  }

  @Test
  void replacingTheCurrentPolicyChangesTheNextVerdictWithoutARestart() {
    var policy = new ReloadableSeverityClassifier(byScore(0.5, 0.9));

    policy.replace(byScore(0.5, 0.6));

    assertThat(policy.assess(OMNI_070).severity()).isEqualTo(ModerationSeverity.ALTA);
    assertThat(policy.thresholdsFor("omni")).isEqualTo(new SeverityThresholds(0.5, 0.6));
  }

  @Test
  void followsTheCategoryMapOfTheCurrentPolicy() {
    var policy = new ReloadableSeverityClassifier(byScore(0.5, 0.9));
    assertThat(policy.categoriesFor("llama-guard")).isEmpty();

    policy.replace(
        new SeverityClassifier(
            Map.of(), Map.of("llama-guard", Map.of("THREAT", ModerationSeverity.ALTA))));

    assertThat(policy.categoriesFor("llama-guard"))
        .contains(Map.of("THREAT", ModerationSeverity.ALTA));
    assertThat(
            policy
                .assess(new ClassificationResult(1.0, true, "threat", "llama-guard"))
                .severity())
        .isEqualTo(ModerationSeverity.ALTA);
  }

  @Test
  void theRouterUsesTheNewPolicyOnTheNextClassificationWithoutRebuildingIt() {
    var policy = new ReloadableSeverityClassifier(byScore(0.5, 0.9));
    var router =
        new RoundRobinModerationRouter(
            List.of(new ModerationClassifierCandidate("omni", request -> OMNI_070)),
            provider -> true,
            policy);
    var request = new ClassificationRequest("texto", List.of(), "curso-42", "student");
    assertThat(router.classify(request)).get().extracting(ProviderVerdict::severity)
        .isEqualTo(ModerationSeverity.MEDIA);

    policy.replace(byScore(0.5, 0.6));

    assertThat(router.classify(request)).get().extracting(ProviderVerdict::severity)
        .isEqualTo(ModerationSeverity.ALTA);
  }

  @Test
  void evictingAnOrganizationReturnsItToTheFallback() {
    var org = java.util.UUID.randomUUID();
    var policy = new ReloadableSeverityClassifier(byScore(0.5, 0.9), () -> java.util.Optional.of(org));
    policy.replace(org, byScore(0.5, 0.6));
    assertThat(policy.assess(OMNI_070).severity()).isEqualTo(ModerationSeverity.ALTA);

    policy.evict(org);

    assertThat(policy.assess(OMNI_070).severity()).isEqualTo(ModerationSeverity.MEDIA);
  }

  @Test
  void rejectsMissingOrSelfReferencingPolicies() {
    var policy = new ReloadableSeverityClassifier(byScore(0.5, 0.9));

    assertThatThrownBy(() -> new ReloadableSeverityClassifier(null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> policy.replace(null)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> policy.replace(policy)).isInstanceOf(IllegalArgumentException.class);
    assertThat(policy.assess(OMNI_070).severity()).isEqualTo(ModerationSeverity.MEDIA);
  }
}
