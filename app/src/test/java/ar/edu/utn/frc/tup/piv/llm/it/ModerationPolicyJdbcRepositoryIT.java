package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyActivation;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyRecord;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyVersion;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityThresholds;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationPolicyPort;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;

/** MOD-H10a (H10a-T02/T03) contra la base real: el repositorio guarda y lee versiones y activaciones. */
class ModerationPolicyJdbcRepositoryIT extends AbstractIntegrationIT {

  @Autowired private ModerationPolicyPort policies;

  @BeforeEach
  void aGoldenVersionToPairWith() {
    jdbc.update(
        "insert into llm.moderation_golden_versions (organization_id, version, labels_hash, reason, case_count)"
            + " values ('a0000000-0000-4000-8000-000000000001', 1, repeat('g', 64), 'it', 0)"
            + " on conflict (organization_id, version) do nothing");
  }

  private PolicyRecord record(int version, Integer parent, double alta) {
    return new PolicyRecord(
        new PolicyVersion(
            version,
            Map.of("omni-moderation", new SeverityThresholds(0.86, alta)),
            Map.of("llama-guard", Map.of("THREAT", ModerationSeverity.ALTA))),
        new PolicyRecord.Corpus(
            "b".repeat(64),
            Map.of("insult", ModerationSeverity.MEDIA, "threat", ModerationSeverity.ALTA),
            Map.of("insult", "INSULT", "scunthorpe", "none"),
            1),
        new PolicyRecord.Origin(parent, "motivo", UUID.randomUUID()),
        null);
  }

  private int saveNext(Integer parent, double alta) {
    int version = policies.lockForWrite();
    policies.save(record(version, parent, alta));
    return version;
  }

  private static PolicyActivation.Provenance by(String reason, String exception) {
    return new PolicyActivation.Provenance(UUID.randomUUID(), reason, exception);
  }

  @Test
  void aSavedVersionIsReadBackWithEveryMapAndTheNextOneGetsTheNextNumber() {
    int first = saveNext(null, 0.92);

    PolicyRecord read = policies.find(first).orElseThrow();

    assertThat(read.policy().thresholds())
        .containsEntry("omni-moderation", new SeverityThresholds(0.86, 0.92));
    assertThat(read.policy().categories().get("llama-guard"))
        .containsEntry("THREAT", ModerationSeverity.ALTA);
    assertThat(read.corpus().policy()).containsEntry("insult", ModerationSeverity.MEDIA);
    assertThat(read.corpus().categoryMap()).containsEntry("scunthorpe", "none");
    assertThat(read.corpus().hash()).isEqualTo("b".repeat(64));
    assertThat(read.corpus().goldenVersion()).isEqualTo(1);
    assertThat(read.origin().parentVersion()).isNull();
    assertThat(read.createdAt()).isNotNull();
    assertThat(policies.lockForWrite()).isEqualTo(first + 1);
    assertThat(policies.versions()).extracting(PolicyRecord::version).contains(first);
    assertThat(policies.find(first + 1000)).isEmpty();
  }

  @Test
  void aVersionKeepsItsParent() {
    int first = saveNext(null, 0.92);
    int second = saveNext(first, 0.95);

    assertThat(policies.find(second).orElseThrow().origin().parentVersion()).isEqualTo(first);
  }

  @Test
  void theActivePolicyIsTheLastActivationAndARollbackIsAnotherRow() {
    int first = saveNext(null, 0.92);
    int second = saveNext(first, 0.95);

    policies.activate(
        new PolicyActivation.Change(first, null, PolicyActivation.Action.ACTIVATE),
        by("primera", null),
        null);
    policies.activate(
        new PolicyActivation.Change(second, first, PolicyActivation.Action.ACTIVATE),
        by("segunda", "examen en 88 %"),
        null);

    assertThat(policies.activeVersion()).contains(second);
    assertThat(policies.active().orElseThrow().thresholds().get("omni-moderation").alta())
        .isEqualTo(0.95);

    PolicyActivation back =
        policies.activate(
            new PolicyActivation.Change(first, second, PolicyActivation.Action.ROLLBACK),
            by("volver", null),
            null);

    assertThat(policies.activeVersion()).contains(first);
    assertThat(policies.active().orElseThrow().version()).isEqualTo(first);
    assertThat(back.seq()).isPositive();
    assertThat(back.change().previousVersion()).isEqualTo(second);
    assertThat(policies.activations().get(0).seq()).isEqualTo(back.seq());
  }

  @Test
  void anActivationKeepsItsExceptionReasonAndIsFoundByItsIdempotencyKey() {
    int version = saveNext(null, 0.92);
    String key = "act-" + UUID.randomUUID();

    PolicyActivation saved =
        policies.activate(
            new PolicyActivation.Change(version, null, PolicyActivation.Action.ACTIVATE),
            by("con excepción", "examen en 88 %"),
            key);

    PolicyActivation found = policies.activationByKey(key).orElseThrow();
    assertThat(found.seq()).isEqualTo(saved.seq());
    assertThat(found.provenance().exceptionReason()).isEqualTo("examen en 88 %");
    assertThat(found.idempotencyKey()).isEqualTo(key);
    assertThat(policies.activationByKey("otra-" + UUID.randomUUID())).isEmpty();
    assertThatThrownBy(
            () ->
                policies.activate(
                    new PolicyActivation.Change(version, null, PolicyActivation.Action.ACTIVATE),
                    by("repetida", null),
                    key))
        .isInstanceOf(DataAccessException.class);
  }
}
