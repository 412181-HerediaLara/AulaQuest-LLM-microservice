package ar.edu.utn.frc.tup.piv.llm.domain.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.notification.NotificationRequest.Kind;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.NotificationRequest.Role;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class NotificationRequestTest {

  private static final UUID SOURCE = UUID.randomUUID();
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID RECIPIENT = UUID.randomUUID();
  private static final UUID SUBJECT = UUID.randomUUID();

  private static NotificationRequest request(UUID source, UUID recipient) {
    return new NotificationRequest(
        source, Kind.EVALUATOR_UNAVAILABLE, COURSE, recipient, Role.ADMIN, SUBJECT);
  }

  @Test
  void idIsStableForTheSameSourceEventAndRecipient() {
    assertThat(request(SOURCE, RECIPIENT).notificationRequestId())
        .isEqualTo(request(SOURCE, RECIPIENT).notificationRequestId());
  }

  @Test
  void idChangesWithTheRecipient() {
    assertThat(request(SOURCE, RECIPIENT).notificationRequestId())
        .isNotEqualTo(request(SOURCE, UUID.randomUUID()).notificationRequestId());
  }

  @Test
  void idChangesWithTheSourceEvent() {
    assertThat(request(SOURCE, RECIPIENT).notificationRequestId())
        .isNotEqualTo(request(UUID.randomUUID(), RECIPIENT).notificationRequestId());
  }

  @Test
  void rejectsMissingRequiredValues() {
    assertThatNullPointerException()
        .isThrownBy(
            () ->
                new NotificationRequest(
                    null, Kind.EVALUATOR_UNAVAILABLE, COURSE, RECIPIENT, Role.ADMIN, SUBJECT));
    assertThatNullPointerException()
        .isThrownBy(
            () -> new NotificationRequest(SOURCE, null, COURSE, RECIPIENT, Role.ADMIN, SUBJECT));
    assertThatNullPointerException()
        .isThrownBy(
            () ->
                new NotificationRequest(
                    SOURCE, Kind.EVALUATOR_UNAVAILABLE, null, RECIPIENT, Role.ADMIN, SUBJECT));
    assertThatNullPointerException()
        .isThrownBy(
            () ->
                new NotificationRequest(
                    SOURCE, Kind.EVALUATOR_UNAVAILABLE, COURSE, RECIPIENT, null, SUBJECT));
    assertThatNullPointerException()
        .isThrownBy(
            () ->
                new NotificationRequest(
                    SOURCE, Kind.EVALUATOR_UNAVAILABLE, COURSE, RECIPIENT, Role.ADMIN, null));
  }

  @Test
  void rejectsANullRecipientAsAPermanentFailure() {
    assertThatThrownBy(
            () ->
                new NotificationRequest(
                    SOURCE, Kind.EVALUATOR_UNAVAILABLE, COURSE, null, Role.ADMIN, SUBJECT))
        .isInstanceOf(PermanentNotificationException.class)
        .hasMessage(NotificationRequest.RECIPIENT_INVALID);
  }
}
