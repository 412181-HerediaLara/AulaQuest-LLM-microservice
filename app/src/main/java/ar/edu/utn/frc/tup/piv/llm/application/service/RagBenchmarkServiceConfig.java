package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.LexicalSearchPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Arma los colaboradores de recuperación agrupados de
 * {@link RagBenchmarkService}. */
@Configuration
public class RagBenchmarkServiceConfig {

  /** @param embeddings vectorización de las consultas
   * @param vectorStore almacén vectorial de búsqueda
   * @param lexicalSearch búsqueda léxica del modo SIN IA
   * @param supportPolicies política de respaldo vigente
   * @param embeddingTimeoutMs timeout de embedding, en milisegundos
   * @return los colaboradores de recuperación agrupados */
  @Bean
  public RagBenchmarkService.Retrieval ragBenchmarkRetrieval(
      EmbeddingInvocationService embeddings,
      VectorStorePort vectorStore,
      LexicalSearchPort lexicalSearch,
      SupportPolicyPort supportPolicies,
      @Value("${llm.rag.embedding-timeout-ms:8000}") long embeddingTimeoutMs) {
    return new RagBenchmarkService.Retrieval(
        embeddings, vectorStore, lexicalSearch, supportPolicies, Duration.ofMillis(embeddingTimeoutMs));
  }
}
