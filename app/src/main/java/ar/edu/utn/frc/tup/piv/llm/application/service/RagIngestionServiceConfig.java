package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.IdempotencyRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DiagramDetectionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.PdfTextExtractionPort;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Arma los records de parámetros agrupados de {@link RagIngestionService} a
 * partir de sus beans. */
@Configuration
public class RagIngestionServiceConfig {

  /** @param textExtractor extrae texto y páginas del PDF
   * @param diagramDetector detecta y decodifica diagramas/imágenes del PDF
   * @return extracción y detección de diagramas agrupadas */
  @Bean
  public RagIngestionService.PdfProcessing ragIngestionPdfProcessing(
      PdfTextExtractionPort textExtractor, DiagramDetectionPort diagramDetector) {
    return new RagIngestionService.PdfProcessing(textExtractor, diagramDetector);
  }

  /** @param maxUploadBytes tamaño máximo permitido del PDF, en bytes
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
}
