package ar.edu.utn.frc.tup.piv.llm.configuration;

import ar.edu.utn.frc.tup.piv.llm.domain.notification.PermanentNotificationException;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.TransientNotificationException;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer.DeadLetterPublisher;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.kafka.ConcurrentKafkaListenerContainerFactoryConfigurer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.BackOff;
import org.springframework.util.backoff.FixedBackOff;

/** Kafka recovery policy for F5 notification consumers only: transient
 * failures retry without a cap, known permanent failures go straight to
 * dead-letter, and unclassified failures retry a bounded number of times
 * before the partition is released. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "llm", name = {"kafka.enabled", "notifications.enabled"},
    havingValue = "true")
public class NotificationKafkaConfiguration {

  /** Smallest accepted delay between attempts. */
  private static final long MIN_RETRY_BACKOFF_MS = 1L;

  /** Smallest accepted bounded-retry budget for unclassified failures. */
  private static final long MIN_RETRY_ATTEMPTS = 1L;

  /** Motivo ciego con el que se libera un fallo no clasificado tras agotar sus
   * reintentos acotados. */
  static final String NOTIFICATION_RETRY_EXHAUSTED = "NOTIFICATION_RETRY_EXHAUSTED";

  /** @param configurer ajustes estándar de Boot
   * @param consumerFactory factory de consumidores configurada
   * @param deadLetterPublisher destino durable de los no procesables
   * @param retryBackoffMs retraso entre intentos
   * @param maxRetryAttempts tope para fallos no clasificados
   * @return factory de listeners específica de F5 */
  @Bean("f5NotificationKafkaListenerContainerFactory")
  public ConcurrentKafkaListenerContainerFactory<Object, Object> notificationListenerFactory(
      ConcurrentKafkaListenerContainerFactoryConfigurer configurer,
      ConsumerFactory<Object, Object> consumerFactory,
      DeadLetterPublisher deadLetterPublisher,
      @Value("${llm.notifications.retry-backoff-ms:5000}") long retryBackoffMs,
      @Value("${llm.notifications.max-retry-attempts:50}") long maxRetryAttempts) {
    if (retryBackoffMs < MIN_RETRY_BACKOFF_MS) {
      throw new IllegalArgumentException("NOTIFICATION_RETRY_BACKOFF_INVALID");
    }
    if (maxRetryAttempts < MIN_RETRY_ATTEMPTS) {
      throw new IllegalArgumentException("NOTIFICATION_MAX_RETRY_ATTEMPTS_INVALID");
    }
    ConcurrentKafkaListenerContainerFactory<Object, Object> factory =
        new ConcurrentKafkaListenerContainerFactory<>();
    configurer.configure(factory, consumerFactory);
    factory.setCommonErrorHandler(
        errorHandler(deadLetterPublisher, retryBackoffMs, maxRetryAttempts));
    return factory;
  }

  /** Arma el handler que aísla la partición: permanente sin reintento,
   * transitorio sin tope y no clasificado con tope antes de dead-letter.
   * @param deadLetterPublisher destino durable de los eventos no procesables
   * @param retryBackoffMs delay between attempts
   * @param maxRetryAttempts tope para fallos no clasificados
   * @return handler de errores de los consumidores F5 */
  static DefaultErrorHandler errorHandler(
      DeadLetterPublisher deadLetterPublisher, long retryBackoffMs, long maxRetryAttempts) {
    BackOff bounded = new FixedBackOff(retryBackoffMs, maxRetryAttempts);
    BackOff unlimited = new FixedBackOff(retryBackoffMs, FixedBackOff.UNLIMITED_ATTEMPTS);
    DefaultErrorHandler handler =
        new DefaultErrorHandler(
            (record, exception) ->
                deadLetterPublisher.send(
                    record.topic(), keyOf(record), valueOf(record), deadLetterReason(exception)),
            bounded);
    handler.addNotRetryableExceptions(PermanentNotificationException.class);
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

  /** Conserva el cuerpo crudo del registro descartado para que sea replayable,
   * en lugar de perderlo silenciosamente.
   * @param record registro fallido
   * @return el cuerpo del mensaje como texto, o {@code null} si no viene */
  private static String valueOf(ConsumerRecord<?, ?> record) {
    return record.value() == null ? null : record.value().toString();
  }

  /** @param failure fallo del consumidor, posiblemente envuelto
   * @return {@code true} si algún eslabón es un fallo transitorio marcado */
  static boolean isTransient(Throwable failure) {
    for (Throwable current = failure; current != null; current = current.getCause()) {
      if (current instanceof TransientNotificationException) {
        return true;
      }
    }
    return false;
  }

  /** @param failure fallo del consumidor, posiblemente envuelto
   * @return el motivo ciego del descarte: el permanente si está marcado, o el
   *     genérico de reintentos agotados */
  static String deadLetterReason(Throwable failure) {
    for (Throwable current = failure; current != null; current = current.getCause()) {
      if (current instanceof PermanentNotificationException permanent) {
        return permanent.reason();
      }
    }
    return NOTIFICATION_RETRY_EXHAUSTED;
  }
}
