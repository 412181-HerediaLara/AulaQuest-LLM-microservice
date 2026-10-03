package ar.edu.utn.frc.tup.piv.llm.moderation.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;

/** Request de POST /moderation/v1/decisions (contrato 1.2.0): candidato que
 * marcó el chat, más su contexto. Campos desconocidos se ignoran.
 * @param idempotencyKey clave de idempotencia del mensaje
 * @param candidate mensaje sospechoso que se juzga
 * @param context hasta 3 mensajes de contexto (-2, -1, +1)
 * @param clientSeverity fuera del contrato: se descarta y se loguea (H03-05) */
public record ModerationDecisionRequest(
    @NotBlank(message = "idempotency_key is required")
        @Size(max = ModerationDecisionRequest.MAX_KEY_LENGTH, message = "idempotency_key must be at most 255 characters")
        @JsonProperty("idempotency_key")
        String idempotencyKey,
    @NotBlank(message = "candidate is required")
        @Size(max = ModerationDecisionRequest.MAX_CANDIDATE_LENGTH, message = "candidate must be at most 4096 characters")
        @JsonProperty("candidate")
        String candidate,
    @Size(max = ModerationDecisionRequest.MAX_CONTEXT_MESSAGES, message = "context has at most 3 messages")
        @JsonProperty("context")
        List<@Valid ContextMessageRequest> context,
    @JsonProperty(value = "severity", access = JsonProperty.Access.WRITE_ONLY)
        Object clientSeverity) {

  /** Longitud máxima de la clave de idempotencia. */
  static final int MAX_KEY_LENGTH = 255;
  /** Longitud máxima del candidato. */
  static final int MAX_CANDIDATE_LENGTH = 4096;
  /** Cantidad máxima de mensajes de contexto. */
  static final int MAX_CONTEXT_MESSAGES = 3;

  /** Normaliza el contexto ausente a una lista vacía inmutable. */
  public ModerationDecisionRequest {
    if (context == null) {
      context = List.of();
    }
    context = List.copyOf(context);
  }
}
