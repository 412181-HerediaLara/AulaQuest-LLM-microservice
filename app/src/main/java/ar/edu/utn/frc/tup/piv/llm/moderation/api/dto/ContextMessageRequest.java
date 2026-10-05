package ar.edu.utn.frc.tup.piv.llm.moderation.api.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.Set;

/** Mensaje de contexto del contrato 1.2.0: -2 y -1 van antes del candidato;
 * +1 es opcional y solo existe en la re-moderación (H-3).
 * @param position posición relativa al candidato
 * @param senderId id seudónimo del emisor
 * @param text texto del mensaje de contexto */
public record ContextMessageRequest(
    @NotNull(message = "position is required") @JsonProperty("position") Integer position,
    @NotBlank(message = "sender_id is required")
        @Size(max = ContextMessageRequest.MAX_SENDER_ID_LENGTH, message = "sender_id must be at most 255 characters")
        @JsonProperty("sender_id")
        String senderId,
    @NotBlank(message = "text is required")
        @Size(max = ContextMessageRequest.MAX_TEXT_LENGTH, message = "text must be at most 512 characters")
        @JsonProperty("text")
        String text) {

  /** Longitud máxima del id del emisor. */
  static final int MAX_SENDER_ID_LENGTH = 255;
  /** Longitud máxima del texto de contexto. */
  static final int MAX_TEXT_LENGTH = 512;
  /** Posiciones válidas del contrato 1.2.0. */
  private static final Set<Integer> KNOWN_POSITIONS = Set.of(-2, -1, 1);

  /** @return true si la posición es -2, -1 o 1 (o falta, que valida NotNull) */
  @JsonIgnore
  @AssertTrue(message = "position must be -2, -1 or 1")
  public boolean isKnownPosition() {
    return position == null || KNOWN_POSITIONS.contains(position);
  }
}
