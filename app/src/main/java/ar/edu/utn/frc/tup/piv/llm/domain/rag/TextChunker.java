package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Segmentación de texto en fragmentos contextuales con solapamiento,
 * respetando fronteras de oraciones cuando es posible. Puro, sin Spring (doc
 * 37 §1) — portado tal cual de
 * `demoLLMSpringAi/.../rag/service/TextChunkerService.java`. */
public final class TextChunker {
  /** Tamaño objetivo aplicado por esta instancia. */
  private final int defaultChunkSize;
  /** Solapamiento aplicado por esta instancia. */
  private final int defaultChunkOverlap;
  /** Largo mínimo, en caracteres, para que un fragmento se conserve. */
  private final int minChunkSize;

  /** Saneador compartido: descarta fragmentos demasiado cortos. */
  private final ChunkSanitizer sanitizer = new ChunkSanitizer();

  /** Largo máximo de una línea para considerarla encabezado de sección
   * (LLM-EP09-H10): una oración larga no es un título. */
  private static final int MAX_SECTION_TITLE_LENGTH = 80;

  /** Largo mínimo de una línea para considerarla encabezado de sección. */
  private static final int MIN_SECTION_TITLE_LENGTH = 3;

  /** Crea el segmentador con límites dinámicos.
   * @param chunkSize tamaño de bloque
   * @param chunkOverlap solapamiento
   * @param minimumChunkSize tamaño mínimo */
  public TextChunker(int chunkSize, int chunkOverlap, int minimumChunkSize) {
    this.defaultChunkSize = chunkSize;
    this.defaultChunkOverlap = chunkOverlap;
    this.minChunkSize = minimumChunkSize;
  }

  /** @return el tamaño objetivo de fragmento configurado, en caracteres */
  public int chunkSize() {
    return defaultChunkSize;
  }

  /** @param courseCohortId cohorte propietaria
   * @param documentId identificador del documento fuente
   * @param documentName nombre del documento fuente
   * @param pages páginas ya extraídas, en orden
   * @return los fragmentos contextuales del documento, purificados */
  public List<DocumentChunk> createChunks(
      UUID courseCohortId, UUID documentId, String documentName, List<ExtractedPage> pages) {
    return createChunks(courseCohortId, documentId, documentName, pages, 0);
  }

  /** @param courseCohortId cohorte propietaria
   * @param documentId identificador del documento fuente
   * @param documentName nombre del documento fuente
   * @param pages páginas ya extraídas, en orden
   * @param reservedChars caracteres reservados para el encabezado (0 = sin reserva)
   * @return los fragmentos, purificados (B4) */
  public List<DocumentChunk> createChunks(
      UUID courseCohortId,
      UUID documentId,
      String documentName,
      List<ExtractedPage> pages,
      int reservedChars) {
    return createChunks(courseCohortId, documentId, documentName, pages, reservedChars, null, null)
        .chunks();
  }

  /** Extrae los fragmentos y reporta las tablas sin prosa descartadas.
   * @param courseCohortId cohorte propietaria
   * @param documentId documento fuente
   * @param documentName nombre del documento
   * @param pages páginas extraídas, en orden
   * @return fragmentos purificados y tablas sin prosa descartadas */
  public ChunkingResult createChunksDetailed(
      UUID courseCohortId,
      UUID documentId,
      String documentName,
      List<ExtractedPage> pages) {
    return createChunks(courseCohortId, documentId, documentName, pages, 0, null, null);
  }

  /** @param courseCohortId cohorte propietaria
   * @param documentId documento fuente
   * @param documentName nombre del documento
   * @param pages páginas extraídas, en orden
   * @param pageType tipo de página de origen, o {@code null}
   * @return fragmentos purificados y descartes por tipo */
  public ChunkingResult createChunksDetailed(
      UUID courseCohortId,
      UUID documentId,
      String documentName,
      List<ExtractedPage> pages,
      String pageType) {
    return createChunks(courseCohortId, documentId, documentName, pages, 0, null, pageType);
  }

  private ChunkingResult createChunks(
      UUID courseCohortId,
      UUID documentId,
      String documentName,
      List<ExtractedPage> pages,
      int reservedChars,
      String inheritedSectionTitle,
      String pageType) {
    int targetSize = Math.max(1, defaultChunkSize - Math.max(0, reservedChars));
    int overlap = Math.max(0, Math.min(defaultChunkOverlap, targetSize - 1));
    List<DocumentChunk> candidates = new ArrayList<>();
    String inherited = inheritedSectionTitle;

    for (ExtractedPage page : pages) {
      // El código no es evidencia citable: se quita antes de partir para que no
      // arrastre el bloque completo ni contamine los índices.
      String pageText = CodeBlocks.withoutCode(page.text());
      if (pageText == null || pageText.isBlank()) {
        continue;
      }

      String ownTitle = headingOf(pageText);
      if (ownTitle != null) {
        inherited = ownTitle;
      }
      String sectionTitle = ownTitle != null ? ownTitle : inherited;
      for (String piece : TextSplitter.splitPage(pageText, targetSize, overlap)) {
        candidates.add(
            DocumentChunk.nuevo(courseCohortId, documentId, documentName, page.pageNumber(), 0, piece)
                .conSeccion(sectionTitle)
                .conFuente(page.sourcePath(), page.sourceRevision())
                .conClasificacion(pageType, null));
      }
    }

    // Se numera DESPUÉS de descartar basura: si un fragmento se filtra, los
    // índices
    // conservados quedan contiguos (0..n-1) en vez de dejar huecos.
    ChunkSanitizer.Sanitization sanitization = sanitizer.sanitizeDetailed(candidates, minChunkSize);
    List<DocumentChunk> valid = sanitization.chunks();
    List<DocumentChunk> chunks = new ArrayList<>(valid.size());
    for (int i = 0; i < valid.size(); i++) {
      DocumentChunk chunk = valid.get(i);
      chunks.add(
          DocumentChunk.nuevo(
                  chunk.courseCohortId(),
                  chunk.documentId(),
                  chunk.documentName(),
                  chunk.pageNumber(),
                  i,
                  chunk.contentText())
              .conSeccion(chunk.sectionTitle())
              .conFuente(chunk.sourcePath(), chunk.sourceRevision())
              .conClasificacion(chunk.pageType(), chunk.imageRef()));
    }
    return new ChunkingResult(
        chunks, sanitization.discardedTableWithoutProse(), sanitization.discardedFigureWithoutText());
  }

  /** Resultado de fragmentar una página.
   * @param chunks fragmentos válidos, con índices contiguos
   * @param discardedTableWithoutProse descartes por tabla sin prosa
   * @param discardedFigureWithoutText descartes por figura sin prosa */
  public record ChunkingResult(
      List<DocumentChunk> chunks, int discardedTableWithoutProse, int discardedFigureWithoutText) {

    /** Compatibilidad con el resultado de dos contadores.
     * @param chunksParam fragmentos válidos
     * @param discardedTableWithoutProseParam descartes por tabla sin prosa */
    public ChunkingResult(List<DocumentChunk> chunksParam, int discardedTableWithoutProseParam) {
      this(chunksParam, discardedTableWithoutProseParam, 0);
    }
  }

  /** Deriva el título de sección de una página de forma determinística, sin IA
   * (LLM-EP09-H10, tarea T×): la primera línea con pinta de encabezado. Si no
   * hay, la sección es nula y el tsvector solo pondera el contenido.
   * @param pageText texto completo de la página
   * @return el encabezado detectado, o {@code null} */
  private static String headingOf(String pageText) {
    if (pageText == null) {
      return null;
    }
    for (String rawLine : pageText.split("\n", -1)) {
      String line = rawLine.strip();
      if (isHeadingLine(line)) {
        return line;
      }
    }
    return null;
  }

  private static boolean isHeadingLine(String line) {
    if (line.length() < MIN_SECTION_TITLE_LENGTH
        || line.length() > MAX_SECTION_TITLE_LENGTH
        || !containsLetter(line)) {
      return false;
    }
    char last = line.charAt(line.length() - 1);
    return last != '.' && last != ',' && last != ';' && last != ':';
  }

  private static boolean containsLetter(String text) {
    for (int i = 0; i < text.length(); i++) {
      if (Character.isLetter(text.charAt(i))) {
        return true;
      }
    }
    return false;
  }

}
