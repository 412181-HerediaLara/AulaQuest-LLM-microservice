package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionEnum;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationDecisionRepositoryPort;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class ModerationReversalServiceTest {

  private ModerationDecisionRepositoryPort decisions;
  private SimpleMeterRegistry meters;
  private ModerationReversalService service;

  @BeforeEach
  void setUp() {
    decisions = mock(ModerationDecisionRepositoryPort.class);
    meters = new SimpleMeterRegistry();
    service = new ModerationReversalService(decisions, meters);
  }

  private static ModerationDecision decision(
      ModerationDecisionEnum verdict, String classifier, String severity) {
    return new ModerationDecision(
            "msg-1",
            verdict,
            new ModerationDecision.ClassifierRun("REASON", classifier, 10L),
            UUID.randomUUID(),
            null,
            null)
        .withSeverity(severity);
  }

  private double count(String provider, String severity) {
    Counter counter =
        meters
            .find(ModerationReversalService.FALSE_POSITIVES)
            .tag("provider", provider)
            .tag("severity", severity)
            .counter();
    return counter == null ? 0 : counter.count();
  }

  @Test
  void anotherMessagesDecisionCannotIncrementFalsePositives() {
    UUID id = UUID.randomUUID();
    when(decisions.findByDecisionId(id))
        .thenReturn(Optional.of(decision(ModerationDecisionEnum.BLOCK, "llama-guard", "ALTA")));
    assertThat(service.record("another-message", id)).isEqualTo(ModerationReversalService.Outcome.MESSAGE_MISMATCH);
    assertThat(count("llama-guard", "HIGH")).isZero();
  }

  @Test
  void blockIsCountedByProviderAndWireSeverity() {
    UUID id = UUID.randomUUID();
    when(decisions.findByDecisionId(id))
        .thenReturn(Optional.of(decision(ModerationDecisionEnum.BLOCK, "llama-guard", "ALTA")));

    assertThat(service.record(id)).isEqualTo(ModerationReversalService.Outcome.COUNTED);
    assertThat(service.record(id)).isEqualTo(ModerationReversalService.Outcome.COUNTED);

    assertThat(count("llama-guard", "HIGH")).isEqualTo(2.0);
  }

  @Test
  void blockWithoutProviderOrSeverityUsesUnknown() {
    UUID id = UUID.randomUUID();
    when(decisions.findByDecisionId(id))
        .thenReturn(Optional.of(decision(ModerationDecisionEnum.BLOCK, " ", "RARA")));

    assertThat(service.record(id)).isEqualTo(ModerationReversalService.Outcome.COUNTED);

    assertThat(count(ModerationReversalService.UNKNOWN, ModerationReversalService.UNKNOWN))
        .isEqualTo(1.0);
  }

  @Test
  void unknownDecisionIsDiscarded() {
    UUID id = UUID.randomUUID();
    when(decisions.findByDecisionId(id)).thenReturn(Optional.empty());

    assertThat(service.record(id)).isEqualTo(ModerationReversalService.Outcome.UNKNOWN_DECISION);
    assertThat(meters.find(ModerationReversalService.FALSE_POSITIVES).counter()).isNull();
  }

  @Test
  void allowIsNotABlock() {
    UUID id = UUID.randomUUID();
    when(decisions.findByDecisionId(id))
        .thenReturn(Optional.of(decision(ModerationDecisionEnum.ALLOW, "omni-moderation", "BAJA")));

    assertThat(service.record(id)).isEqualTo(ModerationReversalService.Outcome.NOT_A_BLOCK);
    assertThat(meters.find(ModerationReversalService.FALSE_POSITIVES).counter()).isNull();
  }

  @Test
  void insideATransactionCountsOnlyAfterCommit() {
    UUID id = UUID.randomUUID();
    when(decisions.findByDecisionId(id))
        .thenReturn(Optional.of(decision(ModerationDecisionEnum.BLOCK, "llama-guard", "ALTA")));

    TransactionSynchronizationManager.initSynchronization();
    try {
      assertThat(service.record(id)).isEqualTo(ModerationReversalService.Outcome.COUNTED);
      assertThat(count("llama-guard", "HIGH")).isZero();

      TransactionSynchronizationManager.getSynchronizations()
          .forEach(TransactionSynchronization::afterCommit);
    } finally {
      TransactionSynchronizationManager.clearSynchronization();
    }

    assertThat(count("llama-guard", "HIGH")).isEqualTo(1.0);
  }

  @Test
  void rolledBackTransactionDoesNotCount() {
    UUID id = UUID.randomUUID();
    when(decisions.findByDecisionId(id))
        .thenReturn(Optional.of(decision(ModerationDecisionEnum.BLOCK, "llama-guard", "ALTA")));

    TransactionSynchronizationManager.initSynchronization();
    try {
      service.record(id);
      TransactionSynchronizationManager.getSynchronizations()
          .forEach(s -> s.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
    } finally {
      TransactionSynchronizationManager.clearSynchronization();
    }

    assertThat(count("llama-guard", "HIGH")).isZero();
  }

  @Test
  void withoutRegistryStillReportsOutcome() {
    UUID id = UUID.randomUUID();
    when(decisions.findByDecisionId(id))
        .thenReturn(Optional.of(decision(ModerationDecisionEnum.BLOCK, "omni-moderation", "MEDIA")));

    assertThat(new ModerationReversalService(decisions, null).record(id))
        .isEqualTo(ModerationReversalService.Outcome.COUNTED);
  }
}
