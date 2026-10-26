package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagChatAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagChatDocumentQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationIdempotencyPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.LexicalSearchPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagModalitySelector;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Arma los records de parámetros agrupados de {@link RagChatService} a partir
 * de sus beans. */
@Configuration
public class RagChatServiceConfig {

  /** Búsqueda léxica del modo SIN IA. */
  private final LexicalSearchPort lexicalSearch;
  /** Modalidad de recuperación vigente (LLM-EP09-H10, T9). */
  private final RagModalitySelector modalitySelector;

  /** @param lexicalSearchParam búsqueda léxica del modo SIN IA (LLM-EP09-H10)
   * @param modalitySelectorParam modalidad de recuperación vigente (T9) */
  public RagChatServiceConfig(
      LexicalSearchPort lexicalSearchParam, RagModalitySelector modalitySelectorParam) {
    this.lexicalSearch = lexicalSearchParam;
    this.modalitySelector = modalitySelectorParam;
  }

  /** @param embeddings vectorización de la pregunta del alumno
   * @param vectorStore almacén vectorial de búsqueda por similitud
   * @param documents repositorio de documentos RAG del curso
   * @param supportPolicies política de respaldo vigente (#3955)
   * @return componentes de recuperación RAG agrupados */
  @Bean
  public RagChatService.RagRetrieval ragChatRetrieval(
      EmbeddingInvocationService embeddings,
      VectorStorePort vectorStore,
      RagChatDocumentQueryPort documents,
      SupportPolicyPort supportPolicies) {
    return new RagChatService.RagRetrieval(
        embeddings, vectorStore, documents, supportPolicies, lexicalSearch, modalitySelector);
  }

  /** @param audit registro de auditoría
   * @param idempotency repositorio de idempotencia
   * @param mapper mapper Jackson para el payload idempotente
   * @param metrics abstenciones por motivo (#3962)
   * @param finance admisión financiera
   * @return auditoría, idempotencia, mapper y métricas agrupados */
  @Bean
  public RagChatService.Bookkeeping ragChatBookkeeping(
      RagChatAuditPort audit, VerificationIdempotencyPort idempotency, ObjectMapper mapper,
      RagMetrics metrics, RagEconomicGate finance) {
    return new RagChatService.Bookkeeping(audit, idempotency, mapper, metrics, finance);
  }

  /** @param modelTimeoutMs timeout de invocación del modelo tutor
   * @param embeddingTimeoutMs timeout de generación del embedding
   * @param maxOutputTokens tope de salida propio del chat RAG
   * @return timeouts agrupados */
  @Bean
  public RagChatService.Timeouts ragChatTimeouts(
      @Value("${llm.tutor.invocation-timeout-ms:8000}") long modelTimeoutMs,
      @Value("${llm.rag.embedding-timeout-ms:8000}") long embeddingTimeoutMs,
      @Value("${llm.rag.chat.max-output-tokens:" + RagChatService.DEFAULT_MAX_OUTPUT_TOKENS + "}")
          int maxOutputTokens) {
    return new RagChatService.Timeouts(modelTimeoutMs, embeddingTimeoutMs, maxOutputTokens);
  }
}
