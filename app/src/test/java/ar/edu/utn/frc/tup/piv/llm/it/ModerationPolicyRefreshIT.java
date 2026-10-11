package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationPolicyService;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ActivatePolicyCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ChangeContext;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.SavePolicyCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusPolicy;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ReloadableSeverityClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityThresholds;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/** MOD-H10a (H10a-T04) con el contexto real: la instancia toma la política que otro activó. */
@TestPropertySource(
    properties = {
      "llm.moderation.policy.refresh-enabled=true",
      "llm.moderation.policy.refresh-delay-ms=300"
    })
class ModerationPolicyRefreshIT extends AbstractIntegrationIT {

  private static final ChangeContext ADMIN =
      new ChangeContext("it", UUID.fromString("33333333-3333-3333-3333-333333333333"));
  private static final ClassificationResult OMNI_090 =
      new ClassificationResult(0.90, true, "OFFENSIVE", "omni-moderation");

  @Autowired private ModerationPolicyService service;
  @Autowired private ReloadableSeverityClassifier policy;

  @Test
  void anActivationDoneByAnotherInstanceReachesThisOneWithoutARestart() {
    jdbc.update(
        "insert into llm.moderation_golden_versions (version, labels_hash, reason, case_count)"
            + " values (1, repeat('g', 64), 'it', 0) on conflict (version) do nothing");
    ModerationSeverity before = policy.assess(OMNI_090).severity();
    int version = service.save(new SavePolicyCommand(
        new CorpusPolicy(Map.of("insult", ModerationSeverity.MEDIA), List.of(), List.of()),
        Map.of("omni-moderation", new SeverityThresholds(0.10, 0.20)),
        Map.of(), Map.of("insult", "INSULT"), 1, ADMIN)).version();

    service.activate(new ActivatePolicyCommand(
        version, service.activeVersion().orElse(null), ADMIN, null, null));

    await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
        assertThat(policy.thresholdsFor("omni-moderation"))
            .isEqualTo(new SeverityThresholds(0.10, 0.20)));
    assertThat(policy.assess(OMNI_090).severity()).isEqualTo(ModerationSeverity.ALTA);
    assertThat(before).isNotEqualTo(ModerationSeverity.ALTA);
  }
}
