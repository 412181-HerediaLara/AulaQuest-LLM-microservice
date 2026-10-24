package ar.edu.utn.frc.tup.piv.llm.configuration;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.StudentBudgetRejected;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer.DeadLetterPublisher;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.kafka.ConcurrentKafkaListenerContainerFactoryConfigurer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.transaction.TransactionException;
import org.springframework.util.backoff.BackOff;
import org.springframework.util.backoff.FixedBackOff;

/** Política de recuperación Kafka de las menciones al agente. La resolución no
 * confirma como FAILED una caída de la base o de la economía (AsyncAPI de
 * {@code AGENT_MENTION_RESOLVED}): esas fallas se reintentan sin tope y con
 * espera, en lugar de agotar en milisegundos los reintentos por defecto y
 * perder la mención sin resultado. Un fallo no clasificado se reintenta con
 * tope y queda en {@code event_dead_letter} para poder reprocesarlo. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "llm.kafka", name = "enabled", havingValue = "true")
public class AgentMentionKafkaConfiguration {

  /** Nombre del bean de la factory que usa el listener de menciones. */
  public static final String CONTAINER_FACTORY = "agentMentionKafkaListenerContainerFactory";

  /** Motivo ciego de un fallo no clasificado tras agotar sus reintentos. */
  static final String RETRY_EXHAUSTED = "AGENT_MENTION_RETRY_EXHAUSTED";

  /** Retraso entre intentos, en milisegundos. */
  static final long RETRY_BACKOFF_MS = 2_000L;

  /** Tope de reintentos de un fallo no clasificado. */
  static final long MAX_RETRY_ATTEMPTS = 5L;

  /** @param configurer ajustes estándar de Boot
   * @param consumerFactory factory de consumidores configurada
   * @param deadLetterPublisher destino durable de los no procesables
   * @return factory de listeners propia de las menciones al agente */
  @Bean(CONTAINER_FACTORY)
  public ConcurrentKafkaListenerContainerFactory<Object, Object> agentMentionListenerFactory(
      ConcurrentKafkaListenerContainerFactoryConfigurer configurer,
      ConsumerFactory<Object, Object> consumerFactory,
      DeadLetterPublisher deadLetterPublisher) {
    ConcurrentKafkaListenerContainerFactory<Object, Object> factory =
        new ConcurrentKafkaListenerContainerFactory<>();
    configurer.configure(factory, consumerFactory);
    factory.setCommonErrorHandler(errorHandler(deadLetterPublisher));
    return factory;
  }

  /** Arma el handler: transitorio sin tope y no clasificado con tope antes del
   * dead-letter.
   * @param deadLetterPublisher destino durable de los eventos no procesables
   * @return handler de errores del consumidor de menciones */
  static DefaultErrorHandler errorHandler(DeadLetterPublisher deadLetterPublisher) {
    BackOff bounded = new FixedBackOff(RETRY_BACKOFF_MS, MAX_RETRY_ATTEMPTS);
    BackOff unlimited = new FixedBackOff(RETRY_BACKOFF_MS, FixedBackOff.UNLIMITED_ATTEMPTS);
    DefaultErrorHandler handler =
        new DefaultErrorHandler(
            (record, exception) ->
                deadLetterPublisher.send(record.topic(), keyOf(record), valueOf(record), RETRY_EXHAUSTED),
            bounded);
    handler.setBackOffFunction(
        (record, exception) -> isTransient(exception) ? unlimited : bounded);
    handler.setCommitRecovered(true);
    return handler;
  }

  /** @param record registro fallido
   * @return la clave del mensaje como texto, o {@code null} si no viene */
  private static String keyOf(ConsumerRecord<?, ?> record) {
    return record.key() == null ? null : record.key().toString();
  }

  /** @param record registro fallido
   * @return el cuerpo del mensaje como texto, o {@code null} si no viene */
  private static String valueOf(ConsumerRecord<?, ?> record) {
    return record.value() == null ? null : record.value().toString();
  }

  /** @param failure fallo del consumidor, posiblemente envuelto
   * @return {@code true} si algún eslabón es una base, transacción o
   *     dependencia económica momentáneamente indisponible */
  static boolean isTransient(Throwable failure) {
    for (Throwable current = failure; current != null; current = current.getCause()) {
      if (current instanceof TransientDataAccessException
          || current instanceof DataAccessResourceFailureException
          || current instanceof TransactionException
          || current instanceof EconomicFailure economic
              && economic.reason() == EconomicFailure.Reason.PERSISTENCE_UNAVAILABLE
          || current instanceof StudentBudgetRejected rejected
              && (rejected.code() == StudentBudgetRejected.Code.DEPENDENCY_UNAVAILABLE
                  || rejected.code() == StudentBudgetRejected.Code.OPERATION_UNAVAILABLE)) {
        return true;
      }
    }
    return false;
  }
}
