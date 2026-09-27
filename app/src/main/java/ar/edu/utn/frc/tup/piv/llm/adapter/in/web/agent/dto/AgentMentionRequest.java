package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Size;

/** @param messageId id del mensaje que contiene la mención.
 * @param cohortId id de la cohorte del curso.
 * @param threadId id del hilo de conversación.
 * @param senderRole rol de quien envía el mensaje.
 * @param studentId id del estudiante remitente.
 * @param text texto del mensaje, limitado a {@value #MAX_TEXT_LENGTH} */
public record AgentMentionRequest(
    @JsonProperty("message_id") String messageId,
    @JsonProperty("cohort_id") String cohortId,
    @JsonProperty("thread_id") String threadId,
    @JsonProperty("sender_role") String senderRole,
    @JsonProperty("student_id") String studentId,
    @Size(max = AgentMentionRequest.MAX_TEXT_LENGTH, message = "text no puede superar los 4096 caracteres")
        @JsonProperty("text")
        String text) {
  /** Longitud máxima aceptada para {@link #text()}. */
  static final int MAX_TEXT_LENGTH = 4096;
}
