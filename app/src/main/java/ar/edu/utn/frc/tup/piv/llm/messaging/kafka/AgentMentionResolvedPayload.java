package ar.edu.utn.frc.tup.piv.llm.messaging.kafka;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

// Payload de AGENT_MENTION_RESOLVED en llm.events (AsyncAPI 9.11.1), en el
// cable
// snake_case. Sale siempre: con respuesta o con el motivo por el que no la hay.
public record AgentMentionResolvedPayload(
    @JsonProperty("request_id") UUID requestId,
    String source,
    @JsonProperty("course_cohort_id") UUID courseCohortId,
    @JsonUnwrapped Place place,
    String status,
    @JsonProperty("reply_text") String replyText,
    List<Citation> citations,
    @JsonProperty("retry_after_seconds") Long retryAfterSeconds,
    @JsonProperty("resolved_at") OffsetDateTime resolvedAt,
    @JsonProperty("reason_code") String reasonCode) {

  /** @param contextType lugar de la mención
   * @param contextId canal o hilo
   * @param messageId mensaje que mencionó */
  public record Place(
      @JsonProperty("context_type") String contextType,
      @JsonProperty("context_id") String contextId,
      @JsonProperty("message_id") String messageId) { }

  /** @param documentId documento citado
   * @param documentName nombre del documento
   * @param pageNumber página, o {@code null}
   * @param chunkIndex fragmento
   * @param excerpt extracto, hasta 300 caracteres */
  public record Citation(
      @JsonProperty("document_id") UUID documentId,
      @JsonProperty("document_name") String documentName,
      @JsonProperty("page_number") Integer pageNumber,
      @JsonProperty("chunk_index") Integer chunkIndex,
      String excerpt) { }
}
