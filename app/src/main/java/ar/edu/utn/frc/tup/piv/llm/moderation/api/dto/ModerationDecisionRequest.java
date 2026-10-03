package ar.edu.utn.frc.tup.piv.llm.moderation.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.Collections;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** @param idempotencyKey id del mensaje y clave de idempotencia
 * @param candidate mensaje sospechoso que se juzga
 * @param context hasta 3 mensajes de contexto
 * @param origin curso, emisor y rol, opcionales (1.2.1)
 * @param clientSeverity descartada y logueada */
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
        List<@NotNull(message = "context must not contain null messages") @Valid ContextMessageRequest> context,
    @JsonUnwrapped @Valid Origin origin,
    @JsonProperty(value = "severity", access = JsonProperty.Access.WRITE_ONLY)
        Object clientSeverity) {

  /** Longitud máxima de la clave de idempotencia. */
  static final int MAX_KEY_LENGTH = 255;
  /** Longitud máxima del candidato. */
  static final int MAX_CANDIDATE_LENGTH = 4096;
  /** Cantidad máxima de mensajes de contexto. */
  static final int MAX_CONTEXT_MESSAGES = 3;

  /** Origen opcional del mensaje (1.2.1), plano en el JSON.
   * @param courseId curso del mensaje
   * @param senderId emisor del candidato
   * @param senderRole rol del emisor */
  public record Origin(
      @Size(max = MAX_KEY_LENGTH, message = "course_id must be at most 255 characters")
          @JsonProperty("course_id")
          String courseId,
      @Size(max = MAX_KEY_LENGTH, message = "sender_id must be at most 255 characters")
          @JsonProperty("sender_id")
          String senderId,
      @Size(max = MAX_KEY_LENGTH, message = "sender_role must be at most 255 characters")
          @JsonProperty("sender_role")
          String senderRole) { }

  /** Normaliza el contexto ausente a una lista vacía inmutable. */
  public ModerationDecisionRequest {
    if (origin == null) {
      origin = new Origin(null, null, null);
    }
    if (context == null) {
      context = List.of();
    }
    // Sin List.copyOf, que lanza NPE ante un null.
    context = Collections.unmodifiableList(new ArrayList<>(context));
  }

  /** @return true si ninguna posición del contexto se repite */
  @JsonIgnore
  @AssertTrue(message = "context positions must not repeat")
  public boolean isContextPositionsUnique() {
    Set<Integer> seen = new HashSet<>();
    return context.stream()
        .filter(Objects::nonNull)
        .map(ContextMessageRequest::position)
        .filter(Objects::nonNull)
        .allMatch(seen::add);
  }
}
