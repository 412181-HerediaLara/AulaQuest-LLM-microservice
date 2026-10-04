package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.tutor;

import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Conversation;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** DTO de frontera HTTP para {@link Conversation}: expone el cable en snake_case
 * sin filtrar el tipo de {@code domain}.
 * @param id identificador de la conversación
 * @param courseCohortId cohorte propietaria
 * @param learnerId alumno participante
 * @param challengeId desafío asociado
 * @param titulo título visible
 * @param estado estado actual de la conversación
 * @param createdAt instante de creación */
public record ConversationResponse(
    UUID id,
    @JsonProperty("course_cohort_id") UUID courseCohortId,
    @JsonProperty("learner_id") UUID learnerId,
    @JsonProperty("challenge_id") UUID challengeId,
    String titulo,
    String estado,
    @JsonProperty("created_at") OffsetDateTime createdAt) {

  /** @param conversation conversación de dominio
   * @return el DTO de frontera equivalente */
  public static ConversationResponse from(Conversation conversation) {
    return new ConversationResponse(
        conversation.id(),
        conversation.courseCohortId(),
        conversation.learnerId(),
        conversation.challengeId(),
        conversation.titulo(),
        conversation.estado(),
        conversation.createdAt());
  }

  /** @param conversations conversaciones de dominio
   * @return los DTO de frontera equivalentes */
  public static List<ConversationResponse> from(List<Conversation> conversations) {
    return conversations.stream().map(ConversationResponse::from).toList();
  }
}
