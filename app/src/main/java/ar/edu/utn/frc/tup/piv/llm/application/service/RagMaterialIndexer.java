package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagIngestionJobRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TextChunker;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Indexa el texto ya extraído de un material del curso (HU 4477, T4486),
 * reutilizando el pipeline de chunking, embeddings y pgvector, con Shadow
 * Indexing atómico al reemplazar una versión.
 *
 * <p>Riesgo aceptado: un trabajo {@code RUNNING} sin {@code markSucceeded} es el
 * que el scheduler recupera cada {@code stale-running-recovery-ms} y manda a DLQ
 * si agotó intentos. No hay heartbeat: un material muy largo puede processing
 * más que el umbral y su documento se contaría como huérfano. Se acepta porque el
 * costo de corregirlo (columna de heartbeat y barrido por_last heartbeat) no está
 * justificado mientras los jobs tarden segundos; si aparecen fuentes de video
 * largas, agregar heartbeat antes que subir el umbral. */
@Service
public class RagMaterialIndexer {
  /** Longitud del extracto de preview guardado con el documento. */
  private static final int PREVIEW_LENGTH = 250;
  /** Largo máximo del nombre visible (columna VARCHAR(255)). */
  private static final int FILE_NAME_MAX_LENGTH = 255;

  /** Almacén vectorial donde se indexan los chunks. */
  private final VectorStorePort vectorStore;
  /** Repositorio de documentos RAG. */
  private final RagDocumentRepository documents;

  /** Cola de ingesta: permite confirmar que el trabajo sigue vigente. */
  private final RagIngestionJobRepository ingestionJobs;
  /** Vectorización de los chunks. */
  private final EmbeddingInvocationService embeddings;
  /** Divide el texto extraído en fragmentos indexables. */
  private final TextChunker chunker;
  /** Timeout aplicado a la generación de embeddings. */
  private final Duration embeddingTimeout;
  /** Envuelve el switch de Shadow Indexing en una transacción. */
  private final TransactionTemplate transactionTemplate;

  /** @param vectorStoreParam almacén vectorial
   * @param documentsParam repositorio de documentos RAG
   * @param ingestionJobsParam repositorio de la cola de ingesta
   * @param embeddingsParam vectorización de chunks
   * @param chunkerParam segmentador de texto configurado
   * @param transactionManagerParam gestor de transacciones del datasource propio
   * @param embeddingTimeoutMs timeout de embeddings, en milisegundos */
  public RagMaterialIndexer(
      VectorStorePort vectorStoreParam,
      RagDocumentRepository documentsParam,
      RagIngestionJobRepository ingestionJobsParam,
      EmbeddingInvocationService embeddingsParam,
      TextChunker chunkerParam,
      PlatformTransactionManager transactionManagerParam,
      @Value("${llm.rag.embedding-timeout-ms:8000}") long embeddingTimeoutMs) {
    this.vectorStore = vectorStoreParam;
    this.documents = documentsParam;
    this.ingestionJobs = ingestionJobsParam;
    this.embeddings = embeddingsParam;
    this.chunker = chunkerParam;
    this.embeddingTimeout = Duration.ofMillis(embeddingTimeoutMs);
    this.transactionTemplate = new TransactionTemplate(transactionManagerParam);
  }

  /** @param job trabajo de ingesta reclamado
   * @param pages páginas del material, en orden
   * @return el documento indexado */
  public RagDocument ingestText(RagIngestionJob job, List<ExtractedPage> pages) {
    UUID courseCohortId = job.courseCohortId();
    String contentId = job.contentId();
    int version = job.version();
    if (courseCohortId == null) {
      throw new IllegalArgumentException("courseCohortId es obligatorio");
    }
    if (pages == null || pages.isEmpty()) {
      throw new IllegalArgumentException("El texto extraído es obligatorio");
    }
    Optional<Integer> activeVersion = documents.activeVersion(courseCohortId, contentId);
    if (activeVersion.filter(indexed -> indexed >= version).isPresent()) {
      // Evento fuera de orden o reentrega: la versión activa ya es igual o más nueva.
      return documents.findActiveByContent(courseCohortId, contentId).get(0);
    }

    String fileName = materialName(job.sourceType(), contentId, job.url());
    UUID documentId = UUID.randomUUID();
    List<DocumentChunk> chunks =
        new ArrayList<>(chunker.createChunks(courseCohortId, documentId, fileName, pages));
    String text = pages.stream().map(ExtractedPage::text).collect(Collectors.joining("\n\n"));
    String preview =
        text.length() > PREVIEW_LENGTH ? text.substring(0, PREVIEW_LENGTH) + "..." : text;
    List<String> chunkTexts = chunks.stream().map(DocumentChunk::contentText).toList();
    // La red (embeddings) queda FUERA de la transacción.
    List<EmbeddingResult> chunkEmbeddings = embeddings.embedBatch(chunkTexts, embeddingTimeout);

    boolean replacing = !documents.findActiveByContent(courseCohortId, contentId).isEmpty();
    RagDocument document =
        new RagDocument(
            new RagDocument.Identity(documentId, courseCohortId, OffsetDateTime.now()),
            new RagDocument.Metadata(
                fileName,
                text.getBytes(StandardCharsets.UTF_8).length,
                pages.size(),
                chunks.size(),
                preview),
            // Si reemplaza, entra inactivo hasta que el switch lo active.
            new RagDocument.Lifecycle(!replacing));

    // Escrituras y switch en una sola transacción: o queda todo, o nada.
    return transactionTemplate.<RagDocument>execute(
        status -> {
          // Última comprobación antes de escribir: si el material se dio de baja
          // mientras se generaban los embeddings, el trabajo ya no está RUNNING y
          // persistir aquí lo resucitaría por encima de la baja.
          if (!ingestionJobs.isRunning(job.id())) {
            throw new MaterialRemovedException(contentId);
          }
          documents.saveMaterial(document, job.source());
          vectorStore.indexChunks(documentId, chunks, chunkEmbeddings);
          if (replacing) {
            documents.replaceActiveMaterial(courseCohortId, contentId, documentId);
          }
          return document;
        });
  }

  /** El material fue dado de baja mientras se procesaba su trabajo: no hay nada
   * que indexar. Se propaga para desenrollar la transacción de escritura, pero
   * el trabajo ya está en DEAD_LETTER (lo canceló el listener), así que el
   * clasificador y las transiciones del worker quedan sin efecto y no se emite
   * evento de fallo: para Tema 02 el material fue retirado, no falló. */
  public static final class MaterialRemovedException extends RuntimeException {
    /** @param contentId material dado de baja */
    public MaterialRemovedException(String contentId) {
      super("El material fue dado de baja mientras se ingestaba [contentId=" + contentId + "]");
    }
  }

  /** @param sourceType tipo de origen del material
   * @param contentId identidad del material
   * @param sourceUrl URL de la que se extrajo el texto
   * @return nombre visible del material, acotado al largo de la columna */
  private String materialName(SourceType sourceType, String contentId, String sourceUrl) {
    String base = sourceUrl != null && !sourceUrl.isBlank() ? sourceUrl : "Material " + contentId;
    if (sourceType == SourceType.VIDEO) {
      base = "Video " + base;
    }
    return base.length() > FILE_NAME_MAX_LENGTH ? base.substring(0, FILE_NAME_MAX_LENGTH) : base;
  }
}
