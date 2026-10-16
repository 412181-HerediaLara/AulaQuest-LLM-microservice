package ar.edu.utn.frc.tup.piv.llm.configuration;

import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer.CourseMaterialListener;
import java.util.function.Supplier;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.kafka.ConcurrentKafkaListenerContainerFactoryConfigurer;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.BackOff;
import org.springframework.util.backoff.FixedBackOff;

/** Política de recuperación Kafka del consumidor de {@code courses.events}. Un
 * evento que pasó la validación pero que la base rechaza (por ejemplo, un valor
 * que no entra en una columna) va a {@code event_dead_letter} sin reintentos, en
 * lugar de agotar los reintentos por defecto y perderse sin rastro. Una base
 * caída o un fallo transitorio se reintenta sin tope, y un fallo no clasificado
 * se reintenta con tope antes de ir al dead-letter. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "llm.kafka", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(RagSourceProperties.class)
public class CourseMaterialKafkaConfiguration {

  /** Nombre del bean de la factory que usa {@link CourseMaterialListener}. */
  public static final String CONTAINER_FACTORY = "courseMaterialKafkaListenerContainerFactory";

  /** Motivo ciego del dato rechazado por la base (restricción o tamaño de columna). */
  static final String DATA_REJECTED = "COURSE_EVENT_DATA_REJECTED";

  /** Motivo ciego de un fallo no clasificado tras agotar sus reintentos. */
  static final String RETRY_EXHAUSTED = "COURSE_EVENT_RETRY_EXHAUSTED";

  /** Retraso entre intentos, en milisegundos. */
  static final long RETRY_BACKOFF_MS = 2_000L;

  /** Tope de reintentos de un fallo no clasificado. */
  static final long MAX_RETRY_ATTEMPTS = 5L;

  /** @param configurer ajustes estándar de Boot
   * @param consumerFactory factory de consumidores configurada
   * @param listener consumidor de material, que redacta la URL prefirmada al
   *     mandar al dead-letter; se resuelve en diferido porque el propio listener
   *     depende de esta factory al registrarse
   * @return factory de listeners propia de {@code courses.events} */
  @Bean(CONTAINER_FACTORY)
  public ConcurrentKafkaListenerContainerFactory<Object, Object> courseMaterialListenerFactory(
      ConcurrentKafkaListenerContainerFactoryConfigurer configurer,
      ConsumerFactory<Object, Object> consumerFactory,
      ObjectProvider<CourseMaterialListener> listener) {
    ConcurrentKafkaListenerContainerFactory<Object, Object> factory =
        new ConcurrentKafkaListenerContainerFactory<>();
    configurer.configure(factory, consumerFactory);
    factory.setCommonErrorHandler(errorHandler(listener::getObject));
    return factory;
  }

  /** Arma el handler: dato rechazado sin reintento, transitorio sin tope y no
   * clasificado con tope antes del dead-letter.
   * @param listener acceso diferido al consumidor que manda al dead-letter con
   *     la URL redactada
   * @return handler de errores del consumidor de {@code courses.events} */
  static DefaultErrorHandler errorHandler(Supplier<CourseMaterialListener> listener) {
    BackOff bounded = new FixedBackOff(RETRY_BACKOFF_MS, MAX_RETRY_ATTEMPTS);
    BackOff unlimited = new FixedBackOff(RETRY_BACKOFF_MS, FixedBackOff.UNLIMITED_ATTEMPTS);
    DefaultErrorHandler handler =
        new DefaultErrorHandler(
            (record, exception) ->
                listener.get().deadLetterUnprocessable(
                    keyOf(record), valueOf(record), deadLetterReason(exception)),
            bounded);
    handler.addNotRetryableExceptions(DataIntegrityViolationException.class);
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
   * @return {@code true} si algún eslabón es una base caída o un fallo
   *     transitorio de acceso a datos */
  static boolean isTransient(Throwable failure) {
    for (Throwable current = failure; current != null; current = current.getCause()) {
      if (current instanceof TransientDataAccessException
          || current instanceof DataAccessResourceFailureException) {
        return true;
      }
    }
    return false;
  }

  /** @param failure fallo del consumidor, posiblemente envuelto
   * @return el motivo ciego del descarte: dato rechazado si la base lo rechazó,
   *     o el genérico de reintentos agotados */
  static String deadLetterReason(Throwable failure) {
    for (Throwable current = failure; current != null; current = current.getCause()) {
      if (current instanceof DataIntegrityViolationException) {
        return DATA_REJECTED;
      }
    }
    return RETRY_EXHAUSTED;
  }
}
