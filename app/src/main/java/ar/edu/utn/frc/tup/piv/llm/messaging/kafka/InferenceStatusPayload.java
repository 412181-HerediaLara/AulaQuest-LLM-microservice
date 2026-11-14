package ar.edu.utn.frc.tup.piv.llm.messaging.kafka;

import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;

/** Payload de los avisos de estado terminal de una inferencia en
 * {@code llm.events}. Es solo un aviso: nunca lleva la salida del modelo.
 * @param inferenceId inferencia, también la Message Key
 * @param courseCohortId curso de la inferencia
 * @param callerService servicio que la pidió
 * @param status {@code COMPLETED}, {@code FAILED} o {@code CANCELLED}
 * @param failureCode motivo seguro de la falla, solo con {@code FAILED}
 * @param externalReference referencia opaca del llamador, si la envió */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record InferenceStatusPayload(
    @JsonProperty("inference_id") UUID inferenceId,
    @JsonProperty("course_cohort_id") UUID courseCohortId,
    @JsonProperty("caller_service") String callerService,
    @JsonProperty("status") String status,
    @JsonProperty("failure_code") String failureCode,
    @JsonProperty("external_reference") String externalReference) {
  /** Prefijo del tipo de evento; lo completa el estado terminal. */
  public static final String EVENT_PREFIX = "INFERENCE_";

  /** @param terminal operación en su estado terminal
   * @param externalReference referencia opaca del llamador, o {@code null}
   * @return el aviso de esa operación */
  public static InferenceStatusPayload of(InferenceOperation terminal, String externalReference) {
    var reason = terminal.detail().failureReason();
    return new InferenceStatusPayload(terminal.key().inferenceId(), terminal.key().courseCohortId(),
        terminal.key().callerService(), terminal.status().name(), reason == null ? null : reason.name(),
        externalReference);
  }

  /** @return el tipo de evento que lleva este payload */
  public String eventType() {
    return EVENT_PREFIX + status;
  }
}
