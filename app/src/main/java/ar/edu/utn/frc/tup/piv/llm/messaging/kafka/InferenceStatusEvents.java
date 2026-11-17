package ar.edu.utn.frc.tup.piv.llm.messaging.kafka;

import ar.edu.utn.frc.tup.piv.llm.application.inference.PracticalInferenceEnabled;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceStatusAnnouncer;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Encola en el outbox el aviso de estado terminal de cada inferencia de
 * Desafíos Prácticos ({@code INFERENCE_COMPLETED}, {@code INFERENCE_FAILED},
 * {@code INFERENCE_CANCELLED}). Solo existe con
 * {@code llm.inference.practical.events.enabled=true}; apagado, el llamador
 * sigue consultando por HTTP como siempre. */
@Component
@PracticalInferenceEnabled
@ConditionalOnProperty(prefix = "llm.inference.practical.events", name = "enabled", havingValue = "true")
public class InferenceStatusEvents implements InferenceStatusAnnouncer {
  /** Outbox de eventos del servicio. */
  private final KafkaEventProducer events;

  /** @param eventsParam outbox de eventos del servicio */
  public InferenceStatusEvents(KafkaEventProducer eventsParam) {
    this.events = eventsParam;
  }

  /** {@inheritDoc} */
  @Override
  public void announce(InferenceOperation terminal, String externalReference) {
    var payload = InferenceStatusPayload.of(terminal, externalReference);
    events.enqueueForCourse(KafkaTopics.LLM_EVENTS, payload.inferenceId().toString(), payload.eventType(),
        payload, payload.courseCohortId());
  }
}
