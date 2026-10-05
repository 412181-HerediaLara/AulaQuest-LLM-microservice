package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.IdempotencyRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DiagramDetectionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.PageClassifier;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import ar.edu.utn.frc.tup.piv.llm.infrastructure.rag.config.RagChunkingProperties;
import ar.edu.utn.frc.tup.piv.llm.infrastructure.rag.config.RagPageClassifierProperties;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TextChunker;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

/** Arma los records de parámetros agrupados de {@link RagIngestionService} a
 * partir de sus beans. */
@Configuration
@EnableConfigurationProperties({RagChunkingProperties.class, RagPageClassifierProperties.class})
public class RagIngestionServiceConfig {

  /** @param textExtractor extrae texto y páginas del documento
   * @param diagramDetector detecta y decodifica diagramas/imágenes del documento
   * @return extracción y detección de diagramas agrupadas */
  @Bean
  public RagIngestionService.DocumentProcessing ragIngestionDocumentProcessing(
      DocumentExtractionPort textExtractor, DiagramDetectionPort diagramDetector) {
    return new RagIngestionService.DocumentProcessing(textExtractor, diagramDetector);
  }

  /** @param maxUploadBytes tamaño máximo permitido del documento, en bytes
   * @param embeddingTimeoutMs timeout de generación de embeddings
   * @return límites de subida agrupados */
  @Bean
  public RagIngestionService.Limits ragIngestionLimits(
      @Value("${llm.rag.max-upload-bytes:26214400}") long maxUploadBytes,
      @Value("${llm.rag.embedding-timeout-ms:8000}") long embeddingTimeoutMs) {
    return new RagIngestionService.Limits(maxUploadBytes, embeddingTimeoutMs);
  }

  /** @param idempotency repositorio de idempotencia
   * @param mapper mapper Jackson para el payload idempotente
   * @return repositorio de idempotencia y mapper agrupados */
  @Bean
  public RagIngestionService.IdempotentUpload ragIngestionIdempotentUpload(
      IdempotencyRepository idempotency, ObjectMapper mapper) {
    return new RagIngestionService.IdempotentUpload(idempotency, mapper);
  }

  /** @param vectorStoreParam almacén vectorial de indexación
   * @param documentsParam repositorio de documentos RAG
   * @param embeddingsParam vectorización de los fragmentos
   * @param chunkerParam segmentador de texto configurado
   * @return colaboradores de indexación agrupados */
  @Bean
  public RagIngestionService.Indexing ragIngestionIndexing(
      VectorStorePort vectorStoreParam,
      RagDocumentRepository documentsParam,
      EmbeddingInvocationService embeddingsParam,
      TextChunker chunkerParam) {
    return new RagIngestionService.Indexing(
        vectorStoreParam, documentsParam, embeddingsParam, chunkerParam);
  }

  /** @param properties propiedades de fragmentación
   * @return segmentador de texto configurado */
  @Bean
  public TextChunker textChunker(RagChunkingProperties properties) {
    return new TextChunker(properties.size(), properties.overlap(), properties.minSize());
  }

  /** @param properties umbrales del clasificador de páginas
   * @return clasificador heurístico de páginas configurado */
  @Bean
  public PageClassifier pageClassifier(RagPageClassifierProperties properties) {
    return new PageClassifier(
        properties.textDensityThreshold(), properties.imageAreaRatioThreshold());
  }
}
