package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotificationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotificationPort.Correlation;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.NotificationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.NotificationRequest.Kind;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.NotificationRequest.Role;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** Verifies the outbox dedupe and relay correlation against a real PostgreSQL. */
class NotificationOutboxAdapterIT extends AbstractIntegrationIT {

  @Autowired
  private NotificationPort notificationPort;

  @Autowired
  private PlatformTransactionManager transactionManager;

  @Test
  @Transactional
  void dedupesByIdempotencyKeyAndStoresRelayCorrelation() {
    UUID source = UUID.randomUUID();
    UUID course = UUID.randomUUID();
    UUID recipient = UUID.randomUUID();
    UUID subject = UUID.randomUUID();
    NotificationRequest request =
        new NotificationRequest(
            source, Kind.EVALUATOR_UNAVAILABLE, course, recipient, Role.ADMIN, subject);
    Correlation correlation =
        new Correlation("req-it", "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01");

    assertThat(notificationPort.request(request, correlation)).isTrue();
    assertThat(notificationPort.request(request, correlation)).isFalse();

    Map<String, Object> row =
        jdbc.queryForMap(
            "select event_type, message_key, request_id, traceparent from llm.event_outbox"
                + " where event_id = ?",
            request.notificationRequestId());
    assertThat(row.get("event_type")).isEqualTo("NOTIFICATION_REQUESTED");
    assertThat(row.get("message_key")).isEqualTo(course.toString());
    assertThat(row.get("request_id")).isEqualTo("req-it");
    assertThat(row.get("traceparent")).isEqualTo(correlation.traceparent());
    assertThat(
            jdbc.queryForObject(
                "select count(*) from llm.event_outbox where event_id = ?",
                Integer.class,
                request.notificationRequestId()))
        .isEqualTo(1);
  }

  @Test
  void rollbackRemovesTheNotificationRequestFromTheOutbox() {
    NotificationRequest request = new NotificationRequest(
        UUID.randomUUID(), Kind.EVALUATOR_UNAVAILABLE, UUID.randomUUID(), UUID.randomUUID(),
        Role.ADMIN, UUID.randomUUID());
    Correlation correlation = new Correlation(
        "req-rollback", "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01");
    new TransactionTemplate(transactionManager).execute(status -> {
      assertThat(notificationPort.request(request, correlation)).isTrue();
      status.setRollbackOnly();
      return null;
    });

    assertThat(jdbc.queryForObject(
        "select count(*) from llm.event_outbox where event_id = ?",
        Integer.class, request.notificationRequestId())).isZero();
  }

  @Test
  void requestOutsideATransactionIsRejected() {
    NotificationRequest request = new NotificationRequest(
        UUID.randomUUID(), Kind.EVALUATOR_UNAVAILABLE, UUID.randomUUID(), UUID.randomUUID(),
        Role.ADMIN, UUID.randomUUID());
    Correlation correlation = new Correlation(
        "req-no-tx", "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01");

    assertThatThrownBy(() -> notificationPort.request(request, correlation))
        .isInstanceOf(IllegalTransactionStateException.class);
    assertThat(jdbc.queryForObject(
        "select count(*) from llm.event_outbox where event_id = ?",
        Integer.class, request.notificationRequestId())).isZero();
  }
}
