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

  /** Distancia mínima desde el inicio para aceptar un límite de párrafo/oración
   * como corte. */
  private static final int MIN_BOUNDARY_DISTANCE_STRONG = 150;
  /** Distancia mínima desde el inicio para aceptar un salto de línea como
   * corte. */
  private static final int MIN_BOUNDARY_DISTANCE_LINE = 100;
  /** Distancia mínima desde el inicio para aceptar un espacio como corte. */
  private static final int MIN_BOUNDARY_DISTANCE_SPACE = 50;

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
    int targetSize = Math.max(1, defaultChunkSize - Math.max(0, reservedChars));
    int overlap = Math.max(0, Math.min(defaultChunkOverlap, targetSize - 1));
    List<DocumentChunk> candidates = new ArrayList<>();

    for (ExtractedPage page : pages) {
      String pageText = page.text();
      if (pageText == null || pageText.isBlank()) {
        continue;
      }

      String sectionTitle = headingOf(pageText);
      for (String piece : splitIntoPieces(pageText, targetSize, overlap)) {
        candidates.add(
            DocumentChunk.nuevo(courseCohortId, documentId, documentName, page.pageNumber(), 0, piece)
                .conSeccion(sectionTitle)
                .conFuente(page.sourcePath(), page.sourceRevision()));
      }
    }

    // Se numera DESPUÉS de descartar basura: si un fragmento se filtra, los
    // índices
    // conservados quedan contiguos (0..n-1) en vez de dejar huecos.
    List<DocumentChunk> valid = sanitizer.sanitize(candidates, minChunkSize);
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
              .conFuente(chunk.sourcePath(), chunk.sourceRevision()));
    }
    return chunks;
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

  private List<String> splitIntoPieces(String text, int targetSize, int overlap) {
    List<String> pieces = new ArrayList<>();
    int textLength = text.length();

    if (textLength <= targetSize) {
      pieces.add(text.trim());
      return pieces;
    }

    int start = 0;
    while (start < textLength) {
      int end = Math.min(start + targetSize, textLength);

      if (end < textLength) {
        int naturalBoundary = findNaturalBoundary(text, start, end);
        if (naturalBoundary > start + (targetSize / 2)) {
          // El límite natural no puede estirar el fragmento más allá de la
          // ventana pedida: un separador que empieza justo en `end` devuelve
          // end+1/end+2 y rompería el tope de `size`.
          end = Math.min(naturalBoundary, end);
        }
      }

      String chunkContent = text.substring(start, end).trim();
      if (!chunkContent.isEmpty()) {
        pieces.add(chunkContent);
      }

      if (end >= textLength) {
        break;
      }
      start = Math.max(end - overlap, start + 1);
    }
    return pieces;
  }

  private int findNaturalBoundary(String text, int start, int end) {
    int paragraphBreak = text.lastIndexOf("\n\n", end);
    if (paragraphBreak > start + MIN_BOUNDARY_DISTANCE_STRONG) {
      return paragraphBreak + 2;
    }

    int sentenceEnd = text.lastIndexOf(". ", end);
    if (sentenceEnd > start + MIN_BOUNDARY_DISTANCE_STRONG) {
      return sentenceEnd + 2;
    }

    int questionEnd = text.lastIndexOf("? ", end);
    if (questionEnd > start + MIN_BOUNDARY_DISTANCE_STRONG) {
      return questionEnd + 2;
    }

    int exclamationEnd = text.lastIndexOf("! ", end);
    if (exclamationEnd > start + MIN_BOUNDARY_DISTANCE_STRONG) {
      return exclamationEnd + 2;
    }

    int lineBreak = text.lastIndexOf('\n', end);
    if (lineBreak > start + MIN_BOUNDARY_DISTANCE_LINE) {
      return lineBreak + 1;
    }

    int space = text.lastIndexOf(' ', end);
    if (space > start + MIN_BOUNDARY_DISTANCE_SPACE) {
      return space + 1;
    }

    return end;
  }
}
