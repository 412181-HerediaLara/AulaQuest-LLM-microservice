package ar.edu.utn.frc.tup.piv.llm.moderation.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.Map;

/** @param messageId id del mensaje a evaluar
 * @param courseId id de curso/cohorte al que pertenece el mensaje
 * @param senderId id del emisor del mensaje
 * @param senderRole rol del emisor del mensaje (alumno, docente, etc.)
 * @param text texto del mensaje a evaluar
 * @param contextFlags flags de contexto adicionales para la evaluación */
public record ModerationDecisionRequest(
    @NotBlank(message = "message_id es obligatorio") @JsonProperty("message_id") String messageId,
    @NotBlank(message = "course_id es obligatorio") @JsonProperty("course_id") String courseId,
    @NotBlank(message = "sender_id es obligatorio")
        @Size(max = ModerationDecisionRequest.MAX_SENDER_ID_LENGTH, message = "sender_id no puede superar los 255 caracteres")
        @JsonProperty("sender_id")
        String senderId,
    @NotBlank(message = "sender_role es obligatorio") @JsonProperty("sender_role")
        String senderRole,
    @NotBlank(message = "text es obligatorio")
        @Size(max = ModerationDecisionRequest.MAX_TEXT_LENGTH, message = "text no puede superar los 4096 caracteres")
        @JsonProperty("text")
        String text,
    @JsonProperty("context_flags") Map<String, Object> contextFlags) {
  /** Longitud máxima permitida para el id del emisor. */
  static final int MAX_SENDER_ID_LENGTH = 255;
  /** Longitud máxima permitida para el texto del mensaje. */
  static final int MAX_TEXT_LENGTH = 4096;
}
