package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagIngestionWorkerQueuePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagMaterialDocumentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagMaterialIndexerQueuePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagVersionAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.PageClassificationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMaterialIndexer;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMetrics;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagQualityService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagVersionActivationService;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.CourseContentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseOrganizationQueryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DiagramDetectionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.HtmlDocumentExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialIndexPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MarkdownExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialStagingPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ObjectDownloadPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.OcrPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.UrlExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VideoTranscriptPort;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Arma los records de parámetros agrupados de {@link RagIngestionJobWorker}. */
@Configuration
public class RagIngestionJobWorkerConfig {

  /** @param pageClassification clasifica y persiste las páginas
   * @param quality evalúa y persiste la calidad
   * @param audit auditoría de transiciones de versión (#3986)
   * @return post-proceso que el indexador escribe con el documento */
  @Bean
  public RagMaterialIndexer.Writers ragMaterialIndexerWriters(
      PageClassificationService pageClassification,
      RagQualityService quality,
      RagVersionAuditPort audit) {
    return new RagMaterialIndexer.Writers(pageClassification, quality, audit);
  }

  /** @param materialIndex indexación configurable (vectores y/o léxico)
   * @param documents repositorio de documentos RAG
   * @param jobs cola interna de trabajos
   * @param writers clasificación, calidad y auditoría
   * @return almacenes y post-proceso que escribe el indexador */
  @Bean
  public RagMaterialIndexer.Stores ragMaterialIndexerStores(
      MaterialIndexPort materialIndex,
      RagMaterialDocumentPort documents,
      RagMaterialIndexerQueuePort jobs,
      RagMaterialIndexer.Writers writers) {
    return new RagMaterialIndexer.Stores(materialIndex, documents, jobs, writers);
  }

  /** @param courseContent descarga de transcripciones de Cursos (VIDEO)
   * @param courseOwners dueños persistidos de cursos
   * @param objectDownload descarga el material por URL prefirmada (T17)
   * @param staging copia del material bajada al recibir el evento
   * @return descargas de material usadas por los extractores */
  @Bean
  public RagIngestionJobWorker.Extractors.Downloads ragIngestionExtractorsDownloads(
      CourseContentPort courseContent,
      ObjectDownloadPort objectDownload,
      MaterialStagingPort staging,
      CourseOrganizationQueryPort courseOwners) {
    return new RagIngestionJobWorker.Extractors.Downloads(courseContent, objectDownload, staging, courseOwners);
  }

  /** @param documentExtraction extracción de documentos y texto (FILE)
   * @param diagramDetector detección de diagramas del PDF (FILE)
   * @param ocr OCR de imágenes publicadas como material (FILE)
   * @param markdown extracción de secciones Markdown (FILE text/markdown)
   * @param html extracción de secciones de un HTML (FILE text/html)
   * @return extractores de archivos */
  @Bean
  public RagIngestionJobWorker.Extractors.Documents ragIngestionDocumentExtractors(
      DocumentExtractionPort documentExtraction,
      DiagramDetectionPort diagramDetector,
      OcrPort ocr,
      MarkdownExtractionPort markdown,
      HtmlDocumentExtractionPort html) {
    return new RagIngestionJobWorker.Extractors.Documents(
        documentExtraction, diagramDetector, ocr, markdown, html);
  }

  /** @param urlExtraction extractor de enlaces (LINK)
   * @param downloads descargas de Cursos y del almacenamiento
   * @param videoTranscript subtítulos del proveedor (VIDEO)
   * @param documents extractores de archivos (FILE)
   * @param repository extractor y límites de repositorios (REPOSITORY)
   * @return extractores por tipo de material */
  @Bean
  public RagIngestionJobWorker.Extractors ragIngestionJobExtractors(
      UrlExtractionPort urlExtraction,
      RagIngestionJobWorker.Extractors.Downloads downloads,
      VideoTranscriptPort videoTranscript,
      RagIngestionJobWorker.Extractors.Documents documents,
      RagIngestionJobWorker.Extractors.Repository repository) {
    return new RagIngestionJobWorker.Extractors(
        urlExtraction, downloads, videoTranscript, documents, repository);
  }

  /** @param repository extractor de repositorios (REPOSITORY)
   * @param repositoryLimits límites configurados del origen REPOSITORY
   * @return extractor y límites agrupados */
  @Bean
  public RagIngestionJobWorker.Extractors.Repository ragIngestionRepository(
      RepositoryExtractionPort repository, RepositoryLimits repositoryLimits) {
    return new RagIngestionJobWorker.Extractors.Repository(repository, repositoryLimits);
  }

  /** @param metrics métricas de observabilidad RAG
   * @param activation activación atómica de versiones
   * @return ciclo de vida del material */
  @Bean
  public RagIngestionJobWorker.Lifecycle ragIngestionLifecycle(
      RagMetrics metrics,
      RagVersionActivationService activation) {
    return new RagIngestionJobWorker.Lifecycle(metrics, activation);
  }

  /** @param jobs cola interna de trabajos
   * @param ingestion servicio de indexado
   * @param extractors extractores por tipo
   * @param failures descarte transaccional
   * @param lifecycle ciclo de vida del material
   * @return dependencias del worker */
  @Bean
  public RagIngestionJobWorker.Dependencies ragIngestionJobDependencies(
      RagIngestionWorkerQueuePort jobs,
      RagMaterialIndexer ingestion,
      RagIngestionJobWorker.Extractors extractors,
      RagIngestionFailureReporter failures,
      RagIngestionJobWorker.Lifecycle lifecycle) {
    return new RagIngestionJobWorker.Dependencies(
        jobs, ingestion, extractors, failures, lifecycle);
  }

  /** @param videoEnabled extracción de video habilitada
   * @param maxUploadBytes tope de bytes del documento
   * @param clock reloj único del servicio
   * @param backoffMs espera antes de cada reintento, en milisegundos
   * @param maxProcessingMs presupuesto de OCR de una imagen, en milisegundos
   * @return opciones de ejecución agrupadas */
  @Bean
  public RagIngestionJobWorker.Options ragIngestionJobOptions(
      @Value("${llm.rag.video.enabled:true}") boolean videoEnabled,
      @Value("${llm.rag.max-upload-bytes:26214400}") long maxUploadBytes,
      Clock clock,
      @Value("${llm.rag.ingestion-backoff-ms:30000,120000,300000}") List<Long> backoffMs,
      @Value("${llm.rag.max-processing-ms:300000}") long maxProcessingMs) {
    return new RagIngestionJobWorker.Options(
        videoEnabled,
        maxUploadBytes,
        clock,
        backoffMs.stream().map(Duration::ofMillis).toList(),
        Duration.ofMillis(maxProcessingMs));
  }
}
