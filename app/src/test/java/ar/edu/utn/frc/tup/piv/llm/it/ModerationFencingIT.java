package ar.edu.utn.frc.tup.piv.llm.it;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.RemoderationWorkItem;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence.ModerationDecisionJdbcRepository;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence.ModerationRemoderationQueueJdbcRepository;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/** Real PostgreSQL regression for expired ownership and historical upgrade metadata. */
class ModerationFencingIT extends AbstractIntegrationIT {
  @Autowired ModerationRemoderationQueueJdbcRepository queue;
  @Autowired ModerationDecisionJdbcRepository decisions;
  @Autowired TransactionTemplate tx;

  private String enqueue() {
    jdbc.update("UPDATE llm.moderation_remoderation_queue SET status = 'DONE' WHERE status = 'PENDING'");
    String message = UUID.randomUUID().toString();
    decisions.insertIfAbsent(ModerationDecision.pending(message, "ENGINE_UNAVAILABLE", "none", 1L, "hash"), null, null, null);
    queue.enqueue(new RemoderationWorkItem(0, message, new RemoderationWorkItem.Origin(null, "sender"), "candidate", List.of(), 0));
    return message;
  }

  @Test
  void expiredClaimCannotWriteAfterAnotherWorkerTakesOwnership() {
    String message = enqueue();
    RemoderationWorkItem first = queue.claimNext(1).getFirst();
    assertThat(first.claim().token()).isNotNull();
    jdbc.update("UPDATE llm.moderation_remoderation_queue SET next_attempt_at = now() - interval '1 second',"
        + " lease_until = now() - interval '1 second' WHERE message_id = ?", message);
    RemoderationWorkItem second = queue.claimNext(1).getFirst();
    assertThat(second.claim().token()).isNotEqualTo(first.claim().token());
    assertThat(second.claim().generation()).isGreaterThan(first.claim().generation());
    assertThat(tx.<Boolean>execute(status -> queue.lockClaim(first))).isFalse();
    assertThat(tx.<Boolean>execute(status -> queue.lockClaim(second))).isTrue();
  }

  @Test
  void expiryFencesAProviderResultAndErasesTransientText() {
    String message = enqueue();
    RemoderationWorkItem owner = queue.claimNext(1).getFirst();
    jdbc.update("UPDATE llm.moderation_remoderation_queue SET enqueued_at = now() - interval '25 hours' WHERE message_id = ?",
        message);
    assertThat(tx.<Boolean>execute(status -> queue.lockClaim(owner))).isFalse();
    assertThat(tx.<Boolean>execute(status -> queue.expire(message, Duration.ofHours(24)))).isTrue();
    assertThat(tx.<Boolean>execute(status -> queue.lockClaim(owner))).isFalse();
    assertThat(jdbc.queryForObject("SELECT candidate FROM llm.moderation_remoderation_queue WHERE message_id = ?",
        String.class, message)).isEmpty();
  }

  @Test
  void newDecisionRetainsOriginWithoutChangingValidReplay() {
    String message = UUID.randomUUID().toString();
    var decision = ModerationDecision.pending(message, "ENGINE_UNAVAILABLE", "none", 1L, "hash");
    decisions.insertCandidate(decision, "course-original", "sender-original");
    assertThat(decisions.originConflicts(message, "course-original", "sender-original")).isFalse();
    assertThat(decisions.originConflicts(message, "another-course", "sender-original")).isTrue();
    assertThat(decisions.originConflicts(message, "course-original", "another-sender")).isTrue();
    assertThat(decisions.insertCandidate(decision, "course-original", "sender-original").getIncidentId())
        .isEqualTo(decision.getIncidentId());
  }

  @Test
  void originalCorrelationSurvivesAnotherRepositoryInstance() {
    MDC.put("requestId", "moderation-original-request");
    MDC.put("traceparent", "00-11111111111111111111111111111111-2222222222222222-01");
    try {
      enqueue();
    } finally {
      MDC.clear();
    }
    var recreated = new ModerationRemoderationQueueJdbcRepository(jdbc, new com.fasterxml.jackson.databind.ObjectMapper());
    RemoderationWorkItem claimed = recreated.claimNext(1).getFirst();
    assertThat(claimed.claim().requestId()).isEqualTo("moderation-original-request");
    assertThat(claimed.claim().traceparent()).contains("11111111111111111111111111111111");
  }
}
