package ar.edu.utn.frc.tup.piv.llm.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import ar.edu.utn.frc.tup.piv.llm.domain.notification.PermanentNotificationException;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.TransientNotificationException;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer.DeadLetterPublisher;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.kafka.ConcurrentKafkaListenerContainerFactoryConfigurer;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.listener.DefaultErrorHandler;

/** Cobertura unitaria de la política de recuperación Kafka de los consumidores F5. */
class NotificationKafkaConfigurationTest {

  private final NotificationKafkaConfiguration configuration = new NotificationKafkaConfiguration();
  private final DeadLetterPublisher deadLetter = mock(DeadLetterPublisher.class);

  @Test
  void factoryConfiguresARecoveryHandler() {
    ConcurrentKafkaListenerContainerFactoryConfigurer configurer =
        mock(ConcurrentKafkaListenerContainerFactoryConfigurer.class);
    ConsumerFactory<Object, Object> consumerFactory = mock(ConsumerFactory.class);

    ConcurrentKafkaListenerContainerFactory<Object, Object> factory =
        configuration.notificationListenerFactory(configurer, consumerFactory, deadLetter, 5000L, 50L);

    assertThat(factory).isNotNull();
    assertThat(factory.getContainerProperties()).isNotNull();
    assertThat(NotificationKafkaConfiguration.errorHandler(deadLetter, 5000L, 50L))
        .isInstanceOf(DefaultErrorHandler.class);
    verify(configurer).configure(factory, consumerFactory);
  }

  @Test
  void aBackoffBelowTheMinimumIsRejected() {
    ConcurrentKafkaListenerContainerFactoryConfigurer configurer =
        mock(ConcurrentKafkaListenerContainerFactoryConfigurer.class);
    ConsumerFactory<Object, Object> consumerFactory = mock(ConsumerFactory.class);

    assertThatThrownBy(
            () ->
                configuration.notificationListenerFactory(
                    configurer, consumerFactory, deadLetter, 0L, 50L))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("NOTIFICATION_RETRY_BACKOFF_INVALID");
    verify(configurer, org.mockito.Mockito.never()).configure(any(), any());
  }

  @Test
  void aBoundedRetryBudgetBelowTheMinimumIsRejected() {
    ConcurrentKafkaListenerContainerFactoryConfigurer configurer =
        mock(ConcurrentKafkaListenerContainerFactoryConfigurer.class);
    ConsumerFactory<Object, Object> consumerFactory = mock(ConsumerFactory.class);

    assertThatThrownBy(
            () ->
                configuration.notificationListenerFactory(
                    configurer, consumerFactory, deadLetter, 5000L, 0L))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("NOTIFICATION_MAX_RETRY_ATTEMPTS_INVALID");
    verify(configurer, org.mockito.Mockito.never()).configure(any(), any());
  }

  @Test
  void transientFailuresAreDetectedThroughWrapping() {
    assertThat(
            NotificationKafkaConfiguration.isTransient(
                new RuntimeException(
                    new TransientNotificationException("RECIPIENT_DIRECTORY_UNAVAILABLE",
                        new RuntimeException("io")))))
        .isTrue();
    assertThat(NotificationKafkaConfiguration.isTransient(new IllegalStateException("unclassified")))
        .isFalse();
  }

  @Test
  void theRecovererPersistsTheRawRecordBodyInsteadOfNull() {
    DefaultErrorHandler handler = NotificationKafkaConfiguration.errorHandler(deadLetter, 5000L, 50L);
    String body = "{\"event_id\":\"e1\",\"event_type\":\"EVALUATOR_UNAVAILABLE\"}";
    ConsumerRecord<String, String> record =
        new ConsumerRecord<>("evaluation-events", 0, 0L, "cohort-key", body);

    handler.handleOne(new PermanentNotificationException("RECIPIENT_INVALID"), record, null, null);

    verify(deadLetter).send("evaluation-events", "cohort-key", body, "RECIPIENT_INVALID");
  }

  @Test
  void permanentFailuresKeepTheirBlindReasonThroughWrapping() {
    assertThat(
            NotificationKafkaConfiguration.deadLetterReason(
                new RuntimeException(
                    new PermanentNotificationException("RECIPIENT_DIRECTORY_FORBIDDEN"))))
        .isEqualTo("RECIPIENT_DIRECTORY_FORBIDDEN");
    assertThat(NotificationKafkaConfiguration.deadLetterReason(new IllegalStateException("bug")))
        .isEqualTo(NotificationKafkaConfiguration.NOTIFICATION_RETRY_EXHAUSTED);
  }
}
