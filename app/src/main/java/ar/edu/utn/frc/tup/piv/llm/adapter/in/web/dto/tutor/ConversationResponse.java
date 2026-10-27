package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.tutor;

import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Conversation;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Message;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

// DTO de frontera HTTP de Conversation; cable snake_case sin exponer domain.
public record ConversationResponse(
    UUID id,
    @JsonProperty("course_cohort_id") UUID courseCohortId,
    @JsonProperty("learner_id") UUID learnerId,
    @JsonProperty("challenge_id") UUID challengeId,
    String titulo,
    String estado,
    @JsonProperty("created_at") OffsetDateTime createdAt,
    // Solo al crearla: el primer mensaje del tutor, con el material del curso.
    @JsonProperty("welcome_message") @JsonInclude(JsonInclude.Include.NON_NULL) String welcomeMessage) {

  /** @param conversation conversación de dominio
   * @return el DTO de frontera equivalente, sin bienvenida */
  public static ConversationResponse from(Conversation conversation) {
    return new ConversationResponse(
        conversation.id(),
        conversation.courseCohortId(),
        conversation.learnerId(),
        conversation.challengeId(),
        conversation.titulo(),
        conversation.estado(),
        conversation.createdAt(),
        null);
  }

  /** @param welcome primer mensaje del tutor, o {@code null}
   * @return el mismo DTO con el texto de la bienvenida */
  public ConversationResponse withWelcome(Message welcome) {
    return new ConversationResponse(id, courseCohortId, learnerId, challengeId, titulo, estado,
        createdAt, welcome == null ? null : welcome.contenido());
  }

  /** @param conversations conversaciones de dominio
   * @return los DTO de frontera equivalentes */
  public static List<ConversationResponse> from(List<Conversation> conversations) {
    return conversations.stream().map(ConversationResponse::from).toList();
  }
}
