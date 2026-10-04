package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagIngestionJobRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMaterialIndexer;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.CourseContentPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.UrlExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VideoTranscriptPort;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Arma los records de parámetros agrupados de {@link RagIngestionJobWorker}. */
@Configuration
public class RagIngestionJobWorkerConfig {

  /** @param vectorStore almacén vectorial
   * @param documents repositorio de documentos RAG
   * @param jobs cola interna de trabajos
   * @return almacenes que escribe el indexador */
  @Bean
  public RagMaterialIndexer.Stores ragMaterialIndexerStores(
      VectorStorePort vectorStore,
      RagDocumentRepository documents,
      RagIngestionJobRepository jobs) {
    return new RagMaterialIndexer.Stores(vectorStore, documents, jobs);
  }

  /** @param urlExtraction extractor de enlaces
   * @param courseContent descarga de contenido de Cursos
   * @param videoTranscript extractor de transcripciones de video
   * @param documentExtraction extracción de documentos
   * @return extractores por tipo de material */
  @Bean
  public RagIngestionJobWorker.Extractors ragIngestionJobExtractors(
      UrlExtractionPort urlExtraction,
      CourseContentPort courseContent,
      VideoTranscriptPort videoTranscript,
      DocumentExtractionPort documentExtraction) {
    return new RagIngestionJobWorker.Extractors(
        urlExtraction, courseContent, videoTranscript, documentExtraction);
  }

  /** @param jobs cola interna de trabajos
   * @param ingestion servicio de indexado
   * @param extractors extractores por tipo de material
   * @return colaboradores de extracción e indexado agrupados */
  @Bean
  public RagIngestionJobWorker.Dependencies ragIngestionJobDependencies(
      RagIngestionJobRepository jobs,
      RagMaterialIndexer ingestion,
      RagIngestionJobWorker.Extractors extractors) {
    return new RagIngestionJobWorker.Dependencies(jobs, ingestion, extractors);
  }

  /** @param eventProducer productor de eventos (outbox)
   * @param videoEnabled extracción de video habilitada
   * @param maxUploadBytes tope de bytes del documento
   * @param clock reloj único del servicio
   * @param backoffMs espera antes de cada reintento, en milisegundos
   * @return opciones de ejecución agrupadas */
  @Bean
  public RagIngestionJobWorker.Options ragIngestionJobOptions(
      KafkaEventProducer eventProducer,
      Clock clock,
      @Value("${llm.rag.video.enabled:true}") boolean videoEnabled,
      @Value("${llm.rag.max-upload-bytes:26214400}") long maxUploadBytes,
      @Value("${llm.rag.ingestion-backoff-ms:30000,120000,300000}") List<Long> backoffMs) {
    return new RagIngestionJobWorker.Options(
        eventProducer,
        videoEnabled,
        maxUploadBytes,
        clock,
        backoffMs.stream().map(Duration::ofMillis).toList());
  }
}
