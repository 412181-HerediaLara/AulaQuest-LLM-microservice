package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpManualChunkRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpManualRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManual;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualConflictException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPdfExtractionException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPdfTooLargeException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPdfValidationException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpSectionRef;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Servicio de ingesta de manuales. */
@Service
public class HelpManualIngestionService {

  /** Logger. */
  private static final Logger LOG = LoggerFactory.getLogger(HelpManualIngestionService.class);

  /** Tamaño máximo bytes. */
  private static final long MAX_FILE_SIZE_BYTES = 10485760L;

  /** Timeout embeddings ms. */
  private static final long EMBEDDING_TIMEOUT_MS = 15000L;

  /** KB por MB. */
  private static final int BYTES_PER_MEGABYTE = 1_048_576;

  /** Repositorio manuales. */
  private final HelpManualRepositoryPort manualRepository;

  /** Repositorio fragmentos. */
  private final HelpManualChunkRepositoryPort chunkRepository;

  /** Error cuando el PDF no sigue la estructura esperada. */
  private static final String STRUCTURE_ERROR = "El manual no sigue la estructura esperada: cada funcionalidad"
      + " debe empezar con un título numerado (ej. 12.1 Título) y tener los cinco apartados"
      + " (1. Lógica del Sistema y Reglas de Negocio, 2. Ubicación en la Interfaz,"
      + " 3. Procedimiento Paso a Paso, 4. Resultado Esperado y Estados del Sistema,"
      + " 5. Errores Comunes, Límites y Reversibilidad).";

  /** Mensaje cuando otra carga del mismo rol compite. */
  private static final String CONFLICT_MESSAGE =
      "Hay otra carga en curso para este rol. Esperá a que termine y reintentá.";

  /** Largo máximo de failure_reason en la base. */
  private static final int MAX_REASON_CHARS = 500;

  /** Largo máximo del texto que se vectoriza. */
  private static final int MAX_EMBEDDING_CHARS = 1500;

  /** Extractor PDF. */
  private final HelpPdfExtractor pdfExtractor;

  /** Lector de la estructura del manual. */
  private final HelpManualParser manualParser;

  /** Servicio embeddings. */
  private final EmbeddingInvocationService embeddingService;

  /** Plantilla transacción. */
  private final TransactionTemplate transactionTemplate;

  /** Tamaño máximo. */
  @Value("${llm.help.manuals.max-file-size-bytes:10485760}")
  private long maxFileSizeBytes = MAX_FILE_SIZE_BYTES;

  /** Timeout embeddings. */
  @Value("${llm.help.manuals.embedding-timeout-ms:15000}")
  private long embeddingTimeoutMs = EMBEDDING_TIMEOUT_MS;

  /**
   * @param manualRepositoryParam repositorio de manuales
   * @param chunkRepositoryParam repositorio de fragmentos
   * @param pdfExtractorParam extractor de páginas PDF
   * @param manualParserParam lector de la estructura del manual
   * @param embeddingServiceParam servicio de embeddings
   * @param transactionManagerParam gestor de transacciones
   */
  public HelpManualIngestionService(
      HelpManualRepositoryPort manualRepositoryParam,
      HelpManualChunkRepositoryPort chunkRepositoryParam,
      HelpPdfExtractor pdfExtractorParam,
      HelpManualParser manualParserParam,
      EmbeddingInvocationService embeddingServiceParam,
      PlatformTransactionManager transactionManagerParam) {
    this.manualRepository = manualRepositoryParam;
    this.chunkRepository = chunkRepositoryParam;
    this.pdfExtractor = pdfExtractorParam;
    this.manualParser = manualParserParam;
    this.embeddingService = embeddingServiceParam;
    this.transactionTemplate = new TransactionTemplate(transactionManagerParam);
  }

  /** Ingesta PDF.
   * @param pdfBytes bytes del PDF
   * @param fileName nombre del archivo
   * @param target audiencia, alcance y organización
   * @param uploadedBy usuario que sube
   * @return manual activado
   */
  public HelpManual ingest(
      byte[] pdfBytes,
      String fileName,
      HelpManualTarget target,
      UUID uploadedBy) {
    validateSize(pdfBytes);
    List<HelpExtractedPage> pages = pdfExtractor.extractPages(pdfBytes);
    HelpManual manual = register(pdfBytes, fileName, target, uploadedBy, pages.size());
    UUID manualId = manual.id();

    List<HelpManualChunk> rawChunks = parseOrFail(manualId, pages);
    List<HelpManualChunk> embeddedChunks = embedOrFail(manualId, rawChunks);
    activate(manual, embeddedChunks);

    LOG.info("Manual activado [id={}, aud={}, ver={}]", manualId, manual.audience(), manual.version());
    return manualRepository.findById(manualId).orElseThrow();
  }

  private void validateSize(byte[] pdfBytes) {
    if (pdfBytes == null || pdfBytes.length == 0) {
      throw new HelpPdfValidationException("El archivo PDF está vacío");
    }
    if (pdfBytes.length > maxFileSizeBytes) {
      throw new HelpPdfTooLargeException(
          "El archivo excede el tamaño máximo de " + (maxFileSizeBytes / BYTES_PER_MEGABYTE) + " MB");
    }
  }

  // Registra la versión en INDEXING; si otra carga ganó el número de versión, 409.
  private HelpManual register(
      byte[] pdfBytes, String fileName, HelpManualTarget target, UUID uploadedBy, int pageCount) {
    int version = manualRepository.nextVersion(target.audience(), target.organizationId());
    HelpManual manual = new HelpManual(
        UUID.randomUUID(), target.scope(), target.organizationId(), target.audience(), version,
        HelpManualStatus.INDEXING, fileName, pdfBytes.length,
        pageCount, 0, pdfBytes, null, uploadedBy, Instant.now(), null);
    try {
      manualRepository.save(manual);
    } catch (DataIntegrityViolationException e) {
      throw new HelpManualConflictException(CONFLICT_MESSAGE, e);
    }
    return manual;
  }

  private List<HelpManualChunk> parseOrFail(UUID manualId, List<HelpExtractedPage> pages) {
    List<HelpManualChunk> chunks;
    try {
      chunks = toChunks(manualId, manualParser.parse(pages));
    } catch (HelpPdfExtractionException e) {
      fail(manualId, e.getMessage());
      throw e;
    }
    if (chunks.isEmpty()) {
      fail(manualId, STRUCTURE_ERROR);
      throw new HelpPdfExtractionException(STRUCTURE_ERROR);
    }
    return chunks;
  }

  private List<HelpManualChunk> embedOrFail(UUID manualId, List<HelpManualChunk> rawChunks) {
    List<String> texts = rawChunks.stream().map(this::embeddingText).toList();
    List<EmbeddingResult> results;
    try {
      results = embeddingService.embedBatch(texts, Duration.ofMillis(embeddingTimeoutMs));
    } catch (Exception e) {
      LOG.error("Fallo embeddings manual {}", manualId, e);
      fail(manualId, "Error generando embeddings: " + e.getMessage());
      throw e;
    }
    List<HelpManualChunk> embedded = new ArrayList<>(rawChunks.size());
    for (int i = 0; i < rawChunks.size(); i++) {
      EmbeddingResult result = results != null && i < results.size() ? results.get(i) : null;
      embedded.add(rawChunks.get(i).withEmbedding(result != null ? result.vector() : null));
    }
    return embedded;
  }

  // Reemplazo atómico: la versión anterior sigue activa si cualquier paso falla.
  private void activate(HelpManual manual, List<HelpManualChunk> chunks) {
    Instant now = Instant.now();
    try {
      transactionTemplate.executeWithoutResult(status -> {
        chunkRepository.saveAll(chunks);
        manualRepository.retireActive(manual.audience(), manual.organizationId());
        manualRepository.updateStatus(manual.id(), HelpManualStatus.ACTIVE, null, now);
        manualRepository.updateCounts(manual.id(), manual.pageCount(), chunks.size());
      });
    } catch (DataIntegrityViolationException e) {
      fail(manual.id(), CONFLICT_MESSAGE);
      throw new HelpManualConflictException(CONFLICT_MESSAGE, e);
    }
  }

  private void fail(UUID manualId, String reason) {
    String safe = reason == null ? "Error de indexación" : reason;
    manualRepository.updateStatus(
        manualId, HelpManualStatus.FAILED,
        safe.length() > MAX_REASON_CHARS ? safe.substring(0, MAX_REASON_CHARS) : safe, null);
  }

  private List<HelpManualChunk> toChunks(UUID manualId, List<HelpParsedFeature> features) {
    List<HelpManualChunk> chunks = new ArrayList<>();
    for (HelpParsedFeature feature : features) {
      feature.blocks().forEach((type, text) -> chunks.add(new HelpManualChunk(
          UUID.randomUUID(), manualId, feature.pageNumber(), chunks.size(), text,
          new HelpSectionRef(feature.groupNumber(), feature.groupTitle(), feature.featureNumber(),
              feature.featureTitle(), type),
          null)));
    }
    return chunks;
  }

  // Texto que se vectoriza: el contexto (grupo y título) más el apartado.
  private String embeddingText(HelpManualChunk chunk) {
    HelpSectionRef ref = chunk.section();
    String text = ref.groupTitle() + " - " + ref.featureTitle() + "\n" + ref.blockType().label()
        + "\n" + chunk.content();
    return text.length() > MAX_EMBEDDING_CHARS ? text.substring(0, MAX_EMBEDDING_CHARS) : text;
  }
}
