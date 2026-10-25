package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringRequest;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.UUID;

/** Minimal creation response: durable identity and status.
 * @param id UUID durable
 * @param status estado
 * @param createdAt alta */
public record AuthoringRequestResponse(
    UUID id, String status, @JsonProperty("created_at") Instant createdAt) {

  /**
   * @param request pedido persistido
   * @return la respuesta del alta
   */
  public static AuthoringRequestResponse of(AuthoringRequest request) {
    return new AuthoringRequestResponse(
        request.id(), request.status().name(), request.createdAt());
  }
}
