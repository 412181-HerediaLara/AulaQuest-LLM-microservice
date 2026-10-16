package ar.edu.utn.frc.tup.piv.llm.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer.CourseMaterialListener;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.kafka.ConcurrentKafkaListenerContainerFactoryConfigurer;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.ListenerExecutionFailedException;
import org.springframework.test.util.ReflectionTestUtils;

/** Cobertura unitaria de la política de recuperación Kafka de {@code courses.events}. */
class CourseMaterialKafkaConfigurationTest {

  private final CourseMaterialKafkaConfiguration configuration =
      new CourseMaterialKafkaConfiguration();
  private final CourseMaterialListener listener = mock(CourseMaterialListener.class);

  @Test
  void factoryConfiguresARecoveryHandler() {
    ConcurrentKafkaListenerContainerFactoryConfigurer configurer =
        mock(ConcurrentKafkaListenerContainerFactoryConfigurer.class);
    ConsumerFactory<Object, Object> consumerFactory = mock(ConsumerFactory.class);
    ObjectProvider<CourseMaterialListener> provider = mock(ObjectProvider.class);

    ConcurrentKafkaListenerContainerFactory<Object, Object> factory =
        configuration.courseMaterialListenerFactory(configurer, consumerFactory, provider);

    assertThat(factory).isNotNull();
    assertThat(ReflectionTestUtils.getField(factory, "commonErrorHandler"))
        .isInstanceOf(DefaultErrorHandler.class);
    verify(configurer).configure(factory, consumerFactory);
    // El listener no se resuelve al armar la factory: evita la dependencia circular.
    verify(provider, never()).getObject();
  }

  @Test
  void aValueTheDatabaseRejectsGoesToDeadLetterWithoutRetries() {
    DefaultErrorHandler handler = CourseMaterialKafkaConfiguration.errorHandler(() -> listener);
    String body = "{\"event_type\":\"COURSE_MATERIAL_PUBLISHED\"}";
    ConsumerRecord<String, String> record =
        new ConsumerRecord<>("courses.events", 0, 99L, "cohort-key", body);
    // Así llega en el server: la base rechaza el insert y el listener lo envuelve.
    Exception failure =
        new ListenerExecutionFailedException(
            "listener failed",
            new DataIntegrityViolationException(
                "value too long for type character varying(64)"));

    boolean recovered = handler.handleOne(failure, record, null, null);

    assertThat(recovered).isTrue();
    verify(listener)
        .deadLetterUnprocessable(
            "cohort-key", body, CourseMaterialKafkaConfiguration.DATA_REJECTED);
  }

  @Test
  void aDownOrTransientDatabaseIsRetriedInsteadOfDeadLettered() {
    assertThat(
            CourseMaterialKafkaConfiguration.isTransient(
                new ListenerExecutionFailedException(
                    "listener failed", new DataAccessResourceFailureException("db down"))))
        .isTrue();
    assertThat(
            CourseMaterialKafkaConfiguration.isTransient(
                new RuntimeException(new CannotAcquireLockException("lock"))))
        .isTrue();
    assertThat(
            CourseMaterialKafkaConfiguration.isTransient(
                new DataIntegrityViolationException("too long")))
        .isFalse();
    assertThat(CourseMaterialKafkaConfiguration.isTransient(new IllegalStateException("bug")))
        .isFalse();
  }

  @Test
  void theDeadLetterReasonIsBlindAndClassified() {
    assertThat(
            CourseMaterialKafkaConfiguration.deadLetterReason(
                new RuntimeException(new DataIntegrityViolationException("too long"))))
        .isEqualTo(CourseMaterialKafkaConfiguration.DATA_REJECTED);
    assertThat(CourseMaterialKafkaConfiguration.deadLetterReason(new IllegalStateException("bug")))
        .isEqualTo(CourseMaterialKafkaConfiguration.RETRY_EXHAUSTED);
  }
}
