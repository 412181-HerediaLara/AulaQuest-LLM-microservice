package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagDocumentIngestionPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationIdempotencyPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DiagramDetectionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.PageClassifier;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialIndexPort;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import ar.edu.utn.frc.tup.piv.llm.infrastructure.rag.config.RagChunkingProperties;
import ar.edu.utn.frc.tup.piv.llm.infrastructure.rag.config.RagIndexProperties;
import ar.edu.utn.frc.tup.piv.llm.infrastructure.rag.config.RagPageClassifierProperties;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TextChunker;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

/** Arma los records de parámetros agrupados de {@link RagIngestionService} a
 * partir de sus beans. */
@Configuration
@EnableConfigurationProperties({
  RagChunkingProperties.class,
  RagPageClassifierProperties.class,
  RagIndexProperties.class
})
public class RagIngestionServiceConfig {

  /** Timeout por defecto de la generación de embeddings, en milisegundos. */
  private static final long DEFAULT_EMBEDDING_TIMEOUT_MS = 8000;

  /** @param textExtractor extrae texto y páginas del documento
   * @param diagramDetector detecta y decodifica diagramas/imágenes del documento
   * @param tableExtraction extrae tablas con líneas del PDF
   * @param ocr reconoce texto de páginas escaneadas
   * @param objectStorage almacena las imágenes extraídas
   * @return extracción, diagramas, tablas, OCR y almacenamiento agrupados */
  @Bean
  public RagIngestionService.DocumentProcessing ragIngestionDocumentProcessing(
      DocumentExtractionPort textExtractor,
      DiagramDetectionPort diagramDetector,
      ar.edu.utn.frc.tup.piv.llm.domain.rag.TableExtractionPort tableExtraction,
      ar.edu.utn.frc.tup.piv.llm.domain.rag.OcrPort ocr,
      ar.edu.utn.frc.tup.piv.llm.domain.rag.ObjectStoragePort objectStorage) {
    return new RagIngestionService.DocumentProcessing(
        textExtractor, diagramDetector, tableExtraction, ocr, objectStorage);
  }

  /** @param maxUploadBytes tamaño máximo permitido del documento, en bytes
   * @param embeddingTimeoutMs timeout de generación de embeddings
   * @param maxProcessingMs tope de tiempo del OCR por documento
   * @return límites de subida agrupados */
  @Bean
  public RagIngestionService.Limits ragIngestionLimits(
      @Value("${llm.rag.max-upload-bytes:26214400}") long maxUploadBytes,
      @Value("${llm.rag.embedding-timeout-ms:8000}") long embeddingTimeoutMs,
      @Value("${llm.rag.max-processing-ms:300000}") long maxProcessingMs) {
    return new RagIngestionService.Limits(maxUploadBytes, embeddingTimeoutMs, maxProcessingMs);
  }

  /** @param idempotency repositorio de idempotencia
   * @param mapper mapper Jackson para el payload idempotente
   * @return repositorio de idempotencia y mapper agrupados */
  @Bean
  public RagIngestionService.IdempotentUpload ragIngestionIdempotentUpload(
      VerificationIdempotencyPort idempotency, ObjectMapper mapper) {
    return new RagIngestionService.IdempotentUpload(idempotency, mapper);
  }

  /** @param pageClassification clasifica y persiste las páginas
   * @param quality evalúa y persiste la calidad
   * @param metrics métricas de observabilidad RAG
   * @return post-proceso del material agrupado */
  @Bean
  public RagIngestionService.PostProcessing ragIngestionPostProcessing(
      PageClassificationService pageClassification,
      RagQualityService quality,
      @org.springframework.beans.factory.annotation.Autowired(required = false) RagMetrics metrics) {
    return new RagIngestionService.PostProcessing(
        pageClassification, quality, metrics != null ? metrics : new RagMetrics());
  }

  /** @param materialIndexParam indexación configurable (vectores y/o léxico)
   * @param documentsParam repositorio de documentos RAG
   * @param embeddingsParam vectorización de los fragmentos
   * @param chunkerParam segmentador de texto configurado
   * @param postProcessingParam clasificación de páginas y calidad
   * @return colaboradores de indexación agrupados */
  @Bean
  public RagIngestionService.Indexing ragIngestionIndexing(
      MaterialIndexPort materialIndexParam,
      RagDocumentIngestionPort documentsParam,
      EmbeddingInvocationService embeddingsParam,
      TextChunker chunkerParam,
      RagIngestionService.PostProcessing postProcessingParam) {
    return new RagIngestionService.Indexing(
        materialIndexParam, documentsParam, embeddingsParam, chunkerParam, postProcessingParam);
  }

  /** @param documentProcessing extracción, tablas, OCR y almacenamiento de imágenes
   * @param embeddings vectorización del contenido
   * @param chunker segmentador del texto OCR y de tablas
   * @param maxProcessingMs tope de tiempo del OCR por documento
   * @param metrics métricas de observabilidad RAG
   * @return constructor de chunks visuales */
  @Bean
  public RagVisualIndexer ragVisualIndexer(
      RagIngestionService.DocumentProcessing documentProcessing,
      EmbeddingInvocationService embeddings,
      TextChunker chunker,
      @Value("${llm.rag.max-processing-ms:300000}") long maxProcessingMs,
      RagMetrics metrics) {
    return new RagVisualIndexer(
        new RagVisualIndexer.Ports(
            documentProcessing.diagramDetector(),
            embeddings,
            documentProcessing.tableExtraction(),
            documentProcessing.ocr(),
            documentProcessing.objectStorage()),
        chunker,
        new RagVisualIndexer.Timeouts(
            java.time.Duration.ofMillis(DEFAULT_EMBEDDING_TIMEOUT_MS),
            java.time.Duration.ofMillis(maxProcessingMs)),
        metrics);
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
