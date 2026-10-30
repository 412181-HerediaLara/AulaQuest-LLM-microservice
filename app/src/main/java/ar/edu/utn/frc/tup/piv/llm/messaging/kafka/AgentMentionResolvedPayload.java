package ar.edu.utn.frc.tup.piv.llm.messaging.kafka;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

// Payload de AGENT_MENTION_RESOLVED en llm.events (AsyncAPI 9.19.0), en el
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

  public record Citation(
      @JsonProperty("document_id") UUID documentId,
      @JsonProperty("document_name") String documentName,
      @JsonProperty("page_number") Integer pageNumber,
      @JsonProperty("chunk_index") Integer chunkIndex,
      String excerpt,
      @JsonProperty("page_type") @JsonInclude(JsonInclude.Include.NON_NULL) String pageType,
      @JsonProperty("similarity") @JsonInclude(JsonInclude.Include.NON_NULL) Double similarity) {

    /** Compatibilidad con citas persistidas antes de enriquecer el registro.
     * @param documentIdParam documento citado
     * @param documentNameParam nombre del documento
     * @param pageNumberParam página del documento
     * @param chunkIndexParam índice del fragmento en la página
     * @param excerptParam extracto citado, sin el ajuste del re-ranking */
    public Citation(
        UUID documentIdParam,
        String documentNameParam,
        Integer pageNumberParam,
        Integer chunkIndexParam,
        String excerptParam) {
      this(documentIdParam, documentNameParam, pageNumberParam, chunkIndexParam, excerptParam,
          null, null);
    }
  }
}
