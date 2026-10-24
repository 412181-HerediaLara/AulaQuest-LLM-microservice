package ar.edu.utn.frc.tup.piv.llm.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.StudentBudgetRejected;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer.DeadLetterPublisher;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.kafka.ConcurrentKafkaListenerContainerFactoryConfigurer;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.ListenerExecutionFailedException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.CannotCreateTransactionException;

/** Cobertura unitaria de la política de recuperación Kafka de las menciones al agente. */
class AgentMentionKafkaConfigurationTest {

  private final DeadLetterPublisher deadLetters = mock(DeadLetterPublisher.class);

  @Test
  void factoryConfiguresARecoveryHandler() {
    ConcurrentKafkaListenerContainerFactoryConfigurer configurer =
        mock(ConcurrentKafkaListenerContainerFactoryConfigurer.class);
    @SuppressWarnings("unchecked")
    ConsumerFactory<Object, Object> consumerFactory = mock(ConsumerFactory.class);

    ConcurrentKafkaListenerContainerFactory<Object, Object> factory =
        new AgentMentionKafkaConfiguration().agentMentionListenerFactory(configurer, consumerFactory, deadLetters);

    assertThat(ReflectionTestUtils.getField(factory, "commonErrorHandler"))
        .isInstanceOf(DefaultErrorHandler.class);
    verify(configurer).configure(factory, consumerFactory);
  }

  @Test
  void aDownDatabaseOrEconomyIsRetriedWithoutLosingTheMention() {
    assertThat(AgentMentionKafkaConfiguration.isTransient(new ListenerExecutionFailedException(
        "listener failed", new DataAccessResourceFailureException("db down")))).isTrue();
    assertThat(AgentMentionKafkaConfiguration.isTransient(
        new CannotCreateTransactionException("no connection"))).isTrue();
    assertThat(AgentMentionKafkaConfiguration.isTransient(
        new EconomicFailure(EconomicFailure.Reason.PERSISTENCE_UNAVAILABLE))).isTrue();
    assertThat(AgentMentionKafkaConfiguration.isTransient(
        new StudentBudgetRejected(StudentBudgetRejected.Code.DEPENDENCY_UNAVAILABLE, null))).isTrue();
    assertThat(AgentMentionKafkaConfiguration.isTransient(
        new StudentBudgetRejected(StudentBudgetRejected.Code.OPERATION_UNAVAILABLE, null))).isTrue();
  }

  @Test
  void anUnclassifiedFailureIsNotRetriedForever() {
    assertThat(AgentMentionKafkaConfiguration.isTransient(
        new DataIntegrityViolationException("value too long"))).isFalse();
    assertThat(AgentMentionKafkaConfiguration.isTransient(
        new EconomicFailure(EconomicFailure.Reason.INSUFFICIENT_BALANCE))).isFalse();
    assertThat(AgentMentionKafkaConfiguration.isTransient(
        new StudentBudgetRejected(StudentBudgetRejected.Code.AI_BALANCE_EXHAUSTED, null))).isFalse();
    assertThat(AgentMentionKafkaConfiguration.isTransient(new IllegalStateException("bug"))).isFalse();
  }

  @Test
  void anExhaustedMentionStaysInTheDeadLetterInsteadOfDisappearing() {
    DefaultErrorHandler handler = AgentMentionKafkaConfiguration.errorHandler(deadLetters);
    String body = "{\"event_type\":\"CHAT_AGENT_MENTIONED\"}";
    ConsumerRecord<String, String> record = new ConsumerRecord<>("chat.events", 0, 7L, "request-1", body);
    // Lo no reintentable va directo al recoverer, sin esperar el backoff.
    handler.addNotRetryableExceptions(IllegalStateException.class);

    boolean recovered = handler.handleOne(
        new ListenerExecutionFailedException("listener failed", new IllegalStateException("bug")),
        record, null, null);

    assertThat(recovered).isTrue();
    verify(deadLetters).send("chat.events", "request-1", body, AgentMentionKafkaConfiguration.RETRY_EXHAUSTED);
  }
}
