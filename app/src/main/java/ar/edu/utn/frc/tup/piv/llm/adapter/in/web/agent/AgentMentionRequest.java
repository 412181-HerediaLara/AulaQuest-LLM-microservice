package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** @param messageId id del mensaje que contiene la mención.
 * @param cohortId id de la cohorte del curso, como texto (acepta UUID o id
 * @param threadId id del hilo de conversación, usado por el circuit breaker
 * @param senderRole rol de quien envía el mensaje (debe estar autorizado
 * @param studentId id del estudiante remitente.
 * @param text texto del mensaje que contiene la mención. */
public record AgentMentionRequest(
    @NotBlank(message = "messageId no puede estar vacío")
        @JsonProperty("messageId")
        @JsonAlias("message_id")
        String messageId,
    @NotBlank(message = "cohortId no puede estar vacío")
        @JsonProperty("cohortId")
        @JsonAlias("cohort_id")
        String cohortId,
    @NotBlank(message = "threadId no puede estar vacío")
        @JsonProperty("threadId")
        @JsonAlias("thread_id")
        String threadId,
    // Sin @NotBlank: un rol ausente se descarta con 204 en MentionSenderValidator
    // (LLM-S18-H02 CA5), no con 400, para no tratar al remitente como error.
    @JsonProperty("senderRole")
        @JsonAlias("sender_role")
        String senderRole,
    @NotBlank(message = "studentId no puede estar vacío")
        @JsonProperty("studentId")
        @JsonAlias("student_id")
        String studentId,
    @NotBlank(message = "text no puede estar vacío") @JsonProperty("text") String text) {

  /** @param messageIdParam id del mensaje.
   * @param cohortIdParam id de cohorte como UUID, o {@code null}.
   * @param threadIdParam id del hilo.
   * @param senderRoleParam rol del remitente.
   * @param studentIdParam id del estudiante.
   * @param textParam texto del mensaje. */
  public AgentMentionRequest(
      String messageIdParam,
      UUID cohortIdParam,
      String threadIdParam,
      String senderRoleParam,
      String studentIdParam,
      String textParam) {
    this(
        messageIdParam,
        cohortIdParam != null ? cohortIdParam.toString() : null,
        threadIdParam,
        senderRoleParam,
        studentIdParam,
        textParam);
  }

  /** Convierte {@link #cohortId()} a UUID; si no es un UUID válido, deriva uno
   * determinístico de sus bytes en vez de fallar.
   * @return UUID de la cohorte, o {@code null} si {@link #cohortId()} es
   *     {@code null} */
  public UUID cohortUuid() {
    if (cohortId == null) {
      return null;
    }
    try {
      return UUID.fromString(cohortId);
    } catch (IllegalArgumentException e) {
      return UUID.nameUUIDFromBytes(cohortId.getBytes(StandardCharsets.UTF_8));
    }
  }
}
