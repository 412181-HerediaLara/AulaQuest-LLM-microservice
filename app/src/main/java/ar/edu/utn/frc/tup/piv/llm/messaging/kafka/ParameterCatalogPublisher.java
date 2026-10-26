package ar.edu.utn.frc.tup.piv.llm.messaging.kafka;

import ar.edu.utn.frc.tup.piv.llm.application.parameter.ParameterCatalog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Declara a Backoffice, en cada arranque, los parámetros de Tema 07.
 * Encola en el outbox local sin esperar al broker; si falla, avisa y
 * reintenta en el próximo arranque. */
@Component
@ConditionalOnProperty(prefix = "llm.kafka", name = "enabled",
    havingValue = "true")
public class ParameterCatalogPublisher {

  /** Evento de la declaración. */
  static final String EVENT_TYPE = "PARAMETER_CATALOG_DECLARED";
  /** Message Key del dominio (Tema 07). */
  static final String MESSAGE_KEY = ParameterCatalog.OWNER;
  /** Logger de esta clase. */
  private static final Logger LOG =
      LoggerFactory.getLogger(ParameterCatalogPublisher.class);

  /** Productor por outbox. */
  private final KafkaEventProducer producer;
  /** Topic donde se declara el catálogo. */
  private final String topic;

  /** @param producerParam productor por outbox
   * @param topicParam topic de eventos de LLM */
  public ParameterCatalogPublisher(KafkaEventProducer producerParam,
      @Value("${llm.parameters.events-topic:" + KafkaTopics.LLM_EVENTS + "}")
      String topicParam) {
    producer = producerParam;
    topic = topicParam;
  }

  /** Encola el catálogo cuando la aplicación terminó de arrancar. */
  @EventListener(ApplicationReadyEvent.class)
  public void declare() {
    try {
      producer.enqueue(topic, MESSAGE_KEY, EVENT_TYPE,
          ParameterCatalogDeclaredPayload.of(ParameterCatalog.OWNER,
              ParameterCatalog.CATALOG_VERSION, ParameterCatalog.parameters()));
    } catch (RuntimeException failure) {
      LOG.warn("No se pudo encolar {}; se reintenta al arrancar", EVENT_TYPE,
          failure);
    }
  }
}
