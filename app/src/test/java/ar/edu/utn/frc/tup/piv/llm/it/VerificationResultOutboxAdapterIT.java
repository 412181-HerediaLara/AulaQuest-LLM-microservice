package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotificationPort.Correlation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationResultPort;
import ar.edu.utn.frc.tup.piv.llm.domain.verification.VerificationResult;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** Verifies the verification-result outbox dedupe and correlation against real PostgreSQL. */
class VerificationResultOutboxAdapterIT extends AbstractIntegrationIT {

  @Autowired
  private VerificationResultPort verificationResultPort;

  @Autowired
  private PlatformTransactionManager transactionManager;

  @Test
  @Transactional
  void dedupesByIdempotencyKeyAndStoresRelayCorrelation() {
    VerificationResult result = new VerificationResult(
        UUID.randomUUID(), UUID.randomUUID(), "QUOTA_EXCEEDED", UUID.randomUUID());
    Correlation correlation =
        new Correlation("req-vr", "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01");

    assertThat(verificationResultPort.publish(result, correlation)).isTrue();
    assertThat(verificationResultPort.publish(result, correlation)).isFalse();

    Map<String, Object> row =
        jdbc.queryForMap(
            "select event_type, message_key, request_id, traceparent, payload->>'reason_code'"
                + " as reason from llm.event_outbox where event_id = ?",
            result.verificationResultId());
    assertThat(row.get("event_type")).isEqualTo("VERIFICATION_RESULT");
    assertThat(row.get("message_key")).isEqualTo(result.courseCohortId().toString());
    assertThat(row.get("request_id")).isEqualTo("req-vr");
    assertThat(row.get("traceparent")).isEqualTo(correlation.traceparent());
    assertThat(row.get("reason")).isEqualTo("QUOTA_EXCEEDED");
    assertThat(jdbc.queryForObject(
        "select count(*) from llm.event_outbox where event_id = ?",
        Integer.class, result.verificationResultId())).isEqualTo(1);
  }

  @Test
  void rollbackRemovesTheVerificationResultFromTheOutbox() {
    VerificationResult result = new VerificationResult(
        UUID.randomUUID(), UUID.randomUUID(), "BACKEND_ERROR", null);
    Correlation correlation = new Correlation(
        "req-vr-rollback", "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01");
    new TransactionTemplate(transactionManager).execute(status -> {
      assertThat(verificationResultPort.publish(result, correlation)).isTrue();
      status.setRollbackOnly();
      return null;
    });

    assertThat(jdbc.queryForObject(
        "select count(*) from llm.event_outbox where event_id = ?",
        Integer.class, result.verificationResultId())).isZero();
  }

  @Test
  void publishOutsideATransactionIsRejected() {
    VerificationResult result = new VerificationResult(
        UUID.randomUUID(), UUID.randomUUID(), "MODEL_UNAVAILABLE", null);
    Correlation correlation = new Correlation(
        "req-vr-no-tx", "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01");

    assertThatThrownBy(() -> verificationResultPort.publish(result, correlation))
        .isInstanceOf(IllegalTransactionStateException.class);
    assertThat(jdbc.queryForObject(
        "select count(*) from llm.event_outbox where event_id = ?",
        Integer.class, result.verificationResultId())).isZero();
  }
}
