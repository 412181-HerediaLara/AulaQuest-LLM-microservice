package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.tutor;

import ar.edu.utn.frc.tup.piv.llm.application.service.TutorInteractionService;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;

/** Respuesta HTTP del tutor, espejo del contrato v1.
 * @param message texto de la respuesta del tutor
 * @param state estado de la respuesta ("completed", "blocked" o "unavailable")
 * @param conversacionId conversación a la que pertenece el turno
 * @param origin de dónde salió el texto; ausente en respuestas viejas
 * @param incidentReason motivo de la intervención; ausente si no hubo */
public record TutorInteractionResponse(
    String message,
    String state,
    @JsonProperty("conversacion_id") UUID conversacionId,
    String origin,
    @JsonProperty("incident_reason") String incidentReason) {

  /** @param response respuesta interna del servicio de tutoría
   * @return el DTO de frontera equivalente */
  public static TutorInteractionResponse from(TutorInteractionService.Response response) {
    var source = response.source();
    return new TutorInteractionResponse(
        response.message(),
        response.state(),
        response.conversacionId(),
        source == null ? null : source.origin(),
        source == null ? null : source.incidentReason());
  }
}
