package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.tutor;

import ar.edu.utn.frc.tup.piv.llm.application.service.TutorInteractionService;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;

/** DTO de frontera HTTP para la respuesta del tutor, espejo de {@code
 * TutorInteractionResponse} del contrato v1 pero sin filtrar el tipo interno de
 * {@code application}.
 * @param message texto de la respuesta del tutor
 * @param state estado de la respuesta ("completed", "blocked" o "unavailable")
 * @param conversacionId conversación a la que pertenece el turno */
public record TutorInteractionResponse(
    String message,
    String state,
    @JsonProperty("conversacion_id") UUID conversacionId) {

  /** @param response respuesta interna del servicio de tutoría
   * @return el DTO de frontera equivalente */
  public static TutorInteractionResponse from(TutorInteractionService.Response response) {
    return new TutorInteractionResponse(
        response.message(), response.state(), response.conversacionId());
  }
}
