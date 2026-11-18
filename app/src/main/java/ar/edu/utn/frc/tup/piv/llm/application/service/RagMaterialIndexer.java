package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagMaterialDocumentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagMaterialDocumentPort.MaterialMetadata;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagMaterialIndexerQueuePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagVersionAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.model.RagActiveVersionCollision;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.IngestionQualityBelowThresholdException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.IngestionQualityEvaluator;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialAlreadyIndexedException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialVersionState;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryMetadata;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialFileName;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.QualityReport;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportedMediaTypes;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TextChunker;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialIndexPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Indexa el texto ya extraído de un material del curso con chunking,
 * embeddings y pgvector, con Shadow Indexing atómico al reemplazar versión.
 *
 * <p>El worker que lo invoca mantiene un heartbeat sobre {@code updated_at}
 * mientras el job está en curso, para que un procesamiento largo no sea
 * recuperado como huérfano por otra instancia. */
@Service
public class RagMaterialIndexer {
  /** Diagnóstico de lotes de embeddings fallidos. */
  private static final Logger LOG = LoggerFactory.getLogger(RagMaterialIndexer.class);
  /** Longitud del extracto de preview guardado con el documento. */
  private static final int PREVIEW_LENGTH = 250;
  /** Regla incumplida cuando el material no produce ningún fragmento. */
  private static final String NO_INDEXABLE_CHUNKS = "NO_INDEXABLE_CHUNKS";

  /** Almacén de indexación configurable (vectores y/o léxico). */
  private final MaterialIndexPort materialIndex;
  /** Repositorio de documentos RAG. */
  private final RagMaterialDocumentPort documents;
  /** Reutilización protegida de material ya indexado. */
  private final RagMaterialReuse reuse;
  /** Clasifica y persiste las páginas del material (HU #3989). */
  private final PageClassificationService pageClassification;
  /** Evalúa y persiste la calidad de la ingesta (HU #3989). */
  private final RagQualityService quality;

  /** Cola de ingesta: permite confirmar que el trabajo sigue vigente. */
  private final RagMaterialIndexerQueuePort ingestionJobs;
  /** Vectorización de los chunks. */
  private final EmbeddingInvocationService embeddings;
  /** Divide el texto extraído en fragmentos indexables. */
  private final TextChunker chunker;
  /** Construye los chunks visuales del PDF (HU #3989). */
  private final RagVisualIndexer visualIndexer;
  /** Timeout aplicado a la generación de embeddings. */
  private final Duration embeddingTimeout;
  /** Envuelve el switch de Shadow Indexing en una transacción. */
  private final TransactionTemplate transactionTemplate;
  /** Auditoría de transiciones de versión (#3986), o {@code null} sin ella. */
  private final RagVersionAuditPort audit;
  /** Organización del curso mientras se indexa (modelo y key suyos). */
  private RowOrganizationScope rows;

  /** Post-proceso que escribe el indexador en la transacción del documento.
   * @param pageClassification clasifica y persiste las páginas
   * @param quality evalúa y persiste la calidad
   * @param audit auditoría de transiciones de versión (#3986), o {@code null} */
  public record Writers(
      PageClassificationService pageClassification,
      RagQualityService quality,
      RagVersionAuditPort audit) { }

  /** Almacenes y post-proceso que escribe el indexador.
   * @param materialIndex indexación configurable (vectores y/o léxico)
   * @param documents repositorio de documentos RAG
   * @param ingestionJobs cola de ingesta, para confirmar que el job sigue vigente
   * @param writers clasificación, calidad y auditoría */
  public record Stores(
      MaterialIndexPort materialIndex,
      RagMaterialDocumentPort documents,
      RagMaterialIndexerQueuePort ingestionJobs,
      Writers writers) {

    /** @param vectorStoreParam almacén vectorial
     * @param documentsParam repositorio de documentos RAG
     * @param ingestionJobsParam cola de ingesta
     * @param pageClassificationParam clasifica y persiste las páginas
     * @param qualityParam evalúa y persiste la calidad */
    public Stores(
        VectorStorePort vectorStoreParam,
        RagMaterialDocumentPort documentsParam,
        RagMaterialIndexerQueuePort ingestionJobsParam,
        PageClassificationService pageClassificationParam,
        RagQualityService qualityParam) {
      this(
          MaterialIndexPort.vectorsOnly(vectorStoreParam),
          documentsParam,
          ingestionJobsParam,
          new Writers(pageClassificationParam, qualityParam, null));
    }
  }

  /** Resultado de indexar un material (#7444/#7611).
   * @param document documento que quedó indexado, que puede ser de una versión
   *     ya existente si el trabajo reutilizó contenido o quedó superado
   * @param reportedVersion versión a reportar a Cursos */
  public record Indexed(RagDocument document, int reportedVersion) { }

  /** @param stores almacenes y post-proceso donde se indexa
   * @param embeddingsParam vectorización de chunks
   * @param chunkerParam segmentador de texto
   * @param visualIndexerParam construye los chunks visuales del PDF
   * @param transactionManagerParam gestor de transacciones
   * @param embeddingTimeoutMs timeout de embeddings, en milisegundos */
  public RagMaterialIndexer(
      Stores stores,
      EmbeddingInvocationService embeddingsParam,
      TextChunker chunkerParam,
      RagVisualIndexer visualIndexerParam,
      PlatformTransactionManager transactionManagerParam,
      @Value("${llm.rag.embedding-timeout-ms:8000}") long embeddingTimeoutMs) {
    this.materialIndex = stores.materialIndex();
    this.documents = stores.documents();
    this.reuse = new RagMaterialReuse(stores.documents(), stores.ingestionJobs());
    this.ingestionJobs = stores.ingestionJobs();
    this.pageClassification = stores.writers().pageClassification();
    this.quality = stores.writers().quality();
    this.audit = stores.writers().audit();
    this.embeddings = embeddingsParam;
    this.chunker = chunkerParam;
    this.visualIndexer = visualIndexerParam;
    this.embeddingTimeout = Duration.ofMillis(embeddingTimeoutMs);
    this.transactionTemplate = new TransactionTemplate(transactionManagerParam);
  }

  /** @param rowsParam organización del curso mientras se indexa; sin ella
   *     (fixtures) se vectoriza en la del llamador */
  @org.springframework.beans.factory.annotation.Autowired
  void setRowOrganizationScope(RowOrganizationScope rowsParam) {
    this.rows = rowsParam;
  }

  /** @param job trabajo de ingesta reclamado
   * @param pages páginas del material, en orden
   * @return el documento indexado y la versión a reportar */
  public Indexed ingestText(RagIngestionJob job, List<ExtractedPage> pages) {
    return ingestText(job, pages, null);
  }

  /** Indexa el texto; reutiliza una versión con el mismo hash sin registrar la
   * nueva (#4605) y devuelve la versión a reportar a Cursos (#7444/#7611).
   * @param job trabajo de ingesta reclamado
   * @param pages páginas del material, en orden
   * @param bytes contenido crudo del PDF, o {@code null} sin archivo
   * @return el documento indexado y la versión a reportar */
  public Indexed ingestText(RagIngestionJob job, List<ExtractedPage> pages, byte[] bytes) {
    // El worker y los listeners pasan por acá: se fija una sola vez la
    // organización del curso antes de vectorizar.
    if (job.courseCohortId() == null || rows == null) {
      return ingestInItsOrganization(job, pages, bytes);
    }
    return rows.call(null, job.courseCohortId(), () -> ingestInItsOrganization(job, pages, bytes));
  }

  private Indexed ingestInItsOrganization(RagIngestionJob job, List<ExtractedPage> pages, byte[] bytes) {
    UUID courseCohortId = job.courseCohortId();
    String contentId = job.contentId();
    int version = job.version();
    if (courseCohortId == null) {
      throw new IllegalArgumentException("courseCohortId es obligatorio");
    }
    if (pages == null || pages.isEmpty()) {
      throw new IllegalArgumentException("El texto extraído es obligatorio");
    }
    String fileName = materialName(job.source(), contentId);
    // unit y topic se aceptan en el contrato por compatibilidad, pero no se
    // aplican al RAG: no participan de filtros ni de la cita.
    MaterialMetadata metadata = new MaterialMetadata(fileName, null, null);
    String contentHash = contentHash(bytes, pages);
    Indexed reused = transactionTemplate.execute(
        status -> reuseWithLanguage(job, contentHash, metadata));
    if (reused != null) {
      return reused;
    }

    UUID documentId = UUID.randomUUID();
    TextChunker.ChunkingResult chunkingResult =
        chunker.createChunksDetailed(courseCohortId, documentId, fileName, pages);
    List<DocumentChunk> chunks =
        new ArrayList<>(chunkingResult.chunks());
    // Un material de imagen se cita como figura (contrato v1.3.0): el indexador
    // visual guarda la imagen y marca sus chunks como FIGURE.
    visualIndexer.classifyImageChunks(
        new RagVisualIndexer.Source(courseCohortId, documentId, fileName),
        job.source().mediaType(),
        bytes,
        chunks);
    // Diagramas, tablas y OCR de páginas leen un PDF con PDFBox (contrato
    // v1.3.0).
    byte[] pdf = SupportedMediaTypes.pdfOnly(job.source().mediaType(), bytes);
    List<ExtractedPage> classifiedPages =
        appendVisualChunks(courseCohortId, documentId, fileName, pdf, pages, chunks);
    List<RagPage> classified = pageClassification.classify(classifiedPages);
    boolean ocrTruncated =
        appendOcrChunks(courseCohortId, documentId, fileName, pdf, classified, chunks);
    requireChunks(job, pages, chunks, chunkingResult.discardedTableWithoutProse());
    String text =
        classifiedPages.stream().map(ExtractedPage::text).collect(Collectors.joining("\n\n"));
    String preview =
        text.length() > PREVIEW_LENGTH ? text.substring(0, PREVIEW_LENGTH) + "..." : text;
    List<String> chunkTexts = chunks.stream().map(DocumentChunk::contentText).toList();
    // La red (embeddings) queda FUERA de la transacción. Se vectoriza por
    // lotes:
    // un lote fallido deja sus fragmentos sin vector, sin abortar todo el job.
    // En
    // modo léxico no se invoca al proveedor (LLM-EP09-H10, CA2).
    List<EmbeddingResult> chunkEmbeddings =
        RagEmbeddingPolicy.whenEnabledForCourse(
            materialIndex.vectorsEnabled(), courseCohortId, () -> embedInLots(chunkTexts));

    boolean replacing = !documents.findActiveByContent(courseCohortId, contentId).isEmpty();
    RagDocument document =
        new RagDocument(
            new RagDocument.Identity(documentId, courseCohortId, OffsetDateTime.now()),
            new RagDocument.Metadata(
                fileName,
                text.getBytes(StandardCharsets.UTF_8).length,
                pages.size(),
                chunks.size(),
                preview,
                job.sourceType().name(),
                version,
                contentId),
            // Si reemplaza, entra inactivo hasta que el switch lo active.
            new RagDocument.Lifecycle(!replacing));

    // Escrituras y switch en una sola transacción: o queda todo, o nada.
    Function<RagDocument, RagDocument> write =
        toWrite -> transactionTemplate.<RagDocument>execute(
        status -> {
          // Última comprobación antes de escribir: si el material se dio de
          // baja
          // mientras se generaban los embeddings, el trabajo ya no está RUNNING
          // y
          // persistir aquí lo resucitaría por encima de la baja.
          if (!ingestionJobs.lockClaim(job)) {
            throw new MaterialRemovedException(contentId);
          }
          // #7608: si otro proceso del mismo material ya escribió, se aborta.
          documents.lockAndRequireNotIndexed(courseCohortId, contentId, contentHash);
          documents.saveMaterial(
              toWrite,
              job.source().conRevision(RepositoryMetadata.revision(pages)),
              contentHash);
          documents.linkMaterial(courseCohortId, contentId, documentId, toWrite.active(), metadata);
          pageClassification.persist(documentId, classified);
          List<ExtractedPage> indexed =
              IngestionQualityEvaluator.withIndexedText(classifiedPages, chunks);
          if (ocrTruncated) {
            quality.evaluateAndPersistIncomplete(
                documentId, courseCohortId, contentId, version, indexed);
          } else {
            quality.evaluateAndPersist(documentId, courseCohortId, contentId, version, indexed);
          }
          materialIndex.indexChunks(documentId, chunks, chunkEmbeddings);
          // Registro 2026-11-17: el índice léxico en el idioma que declara Cursos.
          materialIndex.setLexicalLanguage(documentId, job.source().language());
          auditIndexed(toWrite, contentId, version);
          return toWrite;
        });
    return writeOrYield(job, write, document, metadata);
  }

  /** Busca contenido reutilizable y aplica el idioma de la publicación vigente.
   * @param job trabajo de ingesta
   * @param contentHash huella del contenido
   * @param metadata metadata del material
   * @return documento reutilizado o null si requiere indexación */
  private Indexed reuseWithLanguage(
      RagIngestionJob job, String contentHash, MaterialMetadata metadata) {
    Indexed found = reuse.find(job, contentHash, metadata);
    // La publicación actualiza el idioma al reutilizar contenido, salvo que
    // un trabajo anterior haya sido superado por una versión activa más nueva.
    Optional.ofNullable(found)
        .filter(indexed -> indexed.reportedVersion() == job.version())
        .ifPresent(indexed -> materialIndex.setLexicalLanguage(
            indexed.document().id(), job.source().language()));
    return found;
  }

  /** Un material que no produjo ningún fragmento no sirve al RAG: se rechaza
   * como fallo de calidad en lugar de darlo por indexado.
   * @param job trabajo de ingesta
   * @param pages páginas extraídas
   * @param chunks fragmentos generados
   * @param discardedTables fragmentos descartados por tabla sin texto */
  private static void requireChunks(
      RagIngestionJob job, List<ExtractedPage> pages, List<DocumentChunk> chunks, int discardedTables) {
    if (!chunks.isEmpty()) {
      return;
    }
    QualityReport empty =
        new QualityReport(
            null, job.courseCohortId(), job.contentId(), job.version(), pages.size(), 0.0, 0.0,
            pages.size(), 0, false, null);
    List<String> violations = discardedTables > 0
        ? List.of("TABULAR_DATA_NO_TEXT")
        : List.of(NO_INDEXABLE_CHUNKS);
    throw new IngestionQualityBelowThresholdException(empty, violations);
  }

  /** Escribe la versión o la rehace si otra entró activa (V75).
   * @param job claim del trabajo
   * @param write escritura transaccional de la versión
   * @param document versión a escribir
   * @param metadata metadata propia del material
   * @return la versión escrita con la versión a reportar */
  private Indexed writeOrYield(
      RagIngestionJob job,
      Function<RagDocument, RagDocument> write,
      RagDocument document,
      MaterialMetadata metadata) {
    UUID courseCohortId = document.courseCohortId();
    String contentId = document.contentId();
    int version = document.version();
    try {
      // Escritura nueva o reutilización por huella idéntica: en ambos casos el
      // contenido del job queda indexado y se reporta su versión.
      RagDocument written =
          MaterialAlreadyIndexedException.orExisting(() -> write.apply(document));
      linkOwned(job, written, metadata);
      return new Indexed(written, version);
    } catch (DuplicateKeyException collision) {
      if (!RagActiveVersionCollision.causedByActiveVersion(collision)) {
        throw collision;
      }
      // La transacción fallida quedó abortada: se rehace en una nueva, igual
      // que
      // haría el reintento del job pero sin volver a vectorizar.
      LOG.info(
          "Versión concurrente del mismo material; se reevalúa sin reintentar el job"
              + " [cohorte={}, contentId={}, version={}]",
          courseCohortId,
          contentId,
          version);
      if (documents.activeVersion(courseCohortId, contentId)
          .filter(active -> active >= version)
          .isPresent()) {
        RagDocument active = documents.findActiveByContent(courseCohortId, contentId).get(0);
        linkOwned(job, active, metadata);
        return new Indexed(active, active.version());
      }
      RagDocument passive =
          new RagDocument(
              document.identity(), document.metadata(), new RagDocument.Lifecycle(false));
      RagDocument replayed =
          MaterialAlreadyIndexedException.orExisting(() -> write.apply(passive));
      linkOwned(job, replayed, metadata);
      return new Indexed(replayed, version);
    }
  }


  /** @param job claim vigente
   * @param document documento que se enlaza
   * @param metadata metadata del material */
  private void linkOwned(RagIngestionJob job, RagDocument document, MaterialMetadata metadata) {
    transactionTemplate.executeWithoutResult(status -> {
      if (!ingestionJobs.lockClaim(job)) {
        throw new MaterialRemovedException(job.contentId());
      }
      documents.linkMaterial(job.courseCohortId(), job.contentId(), document.id(), document.active(), metadata);
    });
  }

  /** Registra que la versión quedó lista y, si es la primera del material,
   * que entró activa (#3986). Corre en la transacción de la indexación.
   * @param document versión recién indexada
   * @param contentId material en Tema 02
   * @param version número de versión */
  private void auditIndexed(RagDocument document, String contentId, int version) {
    if (audit == null) {
      return;
    }
    var ref =
        new RagVersionAuditPort.VersionRef(
            document.courseCohortId(), document.id(), contentId, version);
    audit.record(
        new RagVersionAuditPort.Transition(
            ref,
            null,
            MaterialVersionState.READY,
            RagVersionAuditPort.Actor.system(),
            "Versión indexada"));
    if (document.active()) {
      audit.record(
          new RagVersionAuditPort.Transition(
              ref,
              MaterialVersionState.READY,
              MaterialVersionState.ACTIVE,
              RagVersionAuditPort.Actor.system(),
              "Primera versión del material: entra activa"));
    }
  }

  // Diagramas y tablas del PDF recién extraído (HU #3989); sin bytes, no hay.
  private List<ExtractedPage> appendVisualChunks(
      UUID courseCohortId,
      UUID documentId,
      String fileName,
      byte[] bytes,
      List<ExtractedPage> pages,
      List<DocumentChunk> chunks) {
    if (bytes == null || bytes.length == 0) {
      return pages;
    }
    Set<Integer> diagramPages =
        visualIndexer.appendDiagramChunks(courseCohortId, documentId, fileName, bytes, chunks);
    List<ExtractedPage> classifiedPages = visualIndexer.withDiagramSignal(pages, diagramPages);
    visualIndexer.appendTableChunks(courseCohortId, documentId, fileName, bytes, chunks);
    return classifiedPages;
  }

  private boolean appendOcrChunks(
      UUID courseCohortId,
      UUID documentId,
      String fileName,
      byte[] bytes,
      List<RagPage> classified,
      List<DocumentChunk> chunks) {
    if (bytes == null || bytes.length == 0) {
      return false;
    }
    return visualIndexer.appendOcrChunks(
        new RagVisualIndexer.Source(courseCohortId, documentId, fileName),
        bytes,
        classified,
        chunks);
  }

  /** Vectoriza por lotes tolerando fallos parciales: un lote que falla deja sus
   * fragmentos sin vector en vez de abortar la ingesta (consistente con el
   * upload sincrónico).
   * @param texts textos de los fragmentos, en orden
   * @return un resultado por texto; {@code null} si el lote falló */
  private List<EmbeddingResult> embedInLots(List<String> texts) {
    List<EmbeddingResult> results = new ArrayList<>(texts.size());
    for (int from = 0; from < texts.size(); from += RagIngestionService.EMBEDDING_LOT_SIZE) {
      List<String> lot =
          texts.subList(from, Math.min(from + RagIngestionService.EMBEDDING_LOT_SIZE, texts.size()));
      try {
        List<EmbeddingResult> embedded = embeddings.embedBatch(lot, embeddingTimeout);
        for (int i = 0; i < lot.size(); i++) {
          results.add(i < embedded.size() ? embedded.get(i) : null);
        }
      } catch (RuntimeException failure) {
        // Configuración inválida o vector de dimensión incorrecta: no se
        // resuelve reintentando ni con el reindex, así que el job debe fallar.
        RagEmbeddingPolicy.rethrowIfPermanent(failure);
        LOG.warn(
            "Lote de embeddings fallido, fragmentos pendientes [desde={}, hasta={}, motivo={}]",
            from,
            from + lot.size(),
            failure.getClass().getSimpleName());
        results.addAll(java.util.Collections.nCopies(lot.size(), null));
      }
    }
    return results;
  }

  /** @param bytes contenido indexado, o {@code null}
   * @param pages páginas extraídas, usadas como contenido para materiales sin
   *     archivo (LINK/VIDEO)
   * @return el SHA-256 hexadecimal del contenido, o {@code null} si no hay
   *     contenido que hashear */
  private static String contentHash(byte[] bytes, List<ExtractedPage> pages) {
    return RagContentHasher.hash(bytes, pages);
  }

  /** El material fue dado de baja mientras se procesaba su trabajo. Desenrolla
   * la transacción de escritura; el job ya está en DEAD_LETTER y no se emite
   * evento de fallo, porque el material fue retirado, no falló. */
  public static final class MaterialRemovedException extends RuntimeException {
    /** Versión de serialización. */
    private static final long serialVersionUID = 1L;

    /** @param contentId material dado de baja */
    public MaterialRemovedException(String contentId) {
      super("El material fue dado de baja mientras se ingestaba [contentId=" + contentId + "]");
    }
  }

  /** Nombre visible del material: con descriptor usa el {@code fileName} de
   * Cursos; nunca deriva el nombre de {@code source.url()} para FILE (es la URL
   * prefirmada, un secreto). LINK/VIDEO/legacy sí usan su URL.
   * @param source material a indexar
   * @param contentId identidad del material
   * @return nombre visible, acotado al largo de la columna */
  private String materialName(RagIngestionJob.Source source, String contentId) {
    if (source.fileName() != null && !source.fileName().isBlank()) {
      return MaterialFileName.truncate(source.fileName());
    }
    String base =
        source.url() != null && !source.url().isBlank() ? source.url() : "Material " + contentId;
    if (source.sourceType() == SourceType.VIDEO) {
      base = "Video " + base;
    }
    return MaterialFileName.truncate(base);
  }
}
