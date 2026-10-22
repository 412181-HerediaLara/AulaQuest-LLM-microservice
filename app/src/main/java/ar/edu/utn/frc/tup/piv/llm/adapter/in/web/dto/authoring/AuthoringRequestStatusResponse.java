package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringRequest;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.UUID;

/** Estado de un pedido, sin snapshot ni detalles del proveedor.
 * @param id UUID durable
 * @param courseCohortId cohorte
 * @param challengeId desafío
 * @param requestedBy docente delegado
 * @param status estado
 * @param attempts intentos
 * @param createdAt alta
 * @param updatedAt último cambio
 * @param finishedAt fin terminal
 * @param failureCode código seguro
 * @param failureDetail detalle seguro */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AuthoringRequestStatusResponse(
    UUID id,
    @JsonProperty("course_cohort_id") UUID courseCohortId,
    @JsonProperty("challenge_id") UUID challengeId,
    @JsonProperty("requested_by") UUID requestedBy,
    String status,
    int attempts,
    @JsonProperty("created_at") Instant createdAt,
    @JsonProperty("updated_at") Instant updatedAt,
    @JsonProperty("finished_at") Instant finishedAt,
    @JsonProperty("failure_code") String failureCode,
    @JsonProperty("failure_detail") String failureDetail) {

  /**
   * @param request pedido persistido
   * @return la respuesta de estado
   */
  public static AuthoringRequestStatusResponse of(AuthoringRequest request) {
    return new AuthoringRequestStatusResponse(
        request.id(),
        request.courseCohortId(),
        request.challengeId(),
        request.requestedBy(),
        request.status().name(),
        request.attempts(),
        request.createdAt(),
        request.updatedAt(),
        request.finishedAt(),
        request.failure() == null ? null : request.failure().code(),
        request.failure() == null ? null : request.failure().detailSafe());
  }
}
