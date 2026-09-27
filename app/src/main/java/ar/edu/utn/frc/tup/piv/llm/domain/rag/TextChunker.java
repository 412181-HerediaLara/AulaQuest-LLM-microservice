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
  /** Largo objetivo, en caracteres, de cada fragmento antes de buscar un límite
   * natural. */
  private static final int DEFAULT_CHUNK_SIZE = 1000;
  /** Solapamiento, en caracteres, entre fragmentos consecutivos. */
  private static final int DEFAULT_CHUNK_OVERLAP = 200;
  /** Largo mínimo, en caracteres, para que un fragmento se conserve. */
  private static final int MIN_CHUNK_SIZE = 100;
  /** Distancia mínima desde el inicio para aceptar un límite de párrafo/oración
   * como corte. */
  private static final int MIN_BOUNDARY_DISTANCE_STRONG = 150;
  /** Distancia mínima desde el inicio para aceptar un salto de línea como
   * corte. */
  private static final int MIN_BOUNDARY_DISTANCE_LINE = 100;
  /** Distancia mínima desde el inicio para aceptar un espacio como corte. */
  private static final int MIN_BOUNDARY_DISTANCE_SPACE = 50;

  /** Crea el segmentador con sus límites de fragmentación predeterminados. */
  public TextChunker() {
    this.defaultChunkSize = DEFAULT_CHUNK_SIZE;
    this.defaultChunkOverlap = DEFAULT_CHUNK_OVERLAP;
  }

  /** @param documentId identificador del documento fuente
   * @param documentName nombre del documento fuente
   * @param pages páginas ya extraídas del PDF, en orden
   * @return los fragmentos contextuales del documento */
  public List<DocumentChunk> createChunks(
      UUID documentId, String documentName, List<ExtractedPage> pages) {
    List<DocumentChunk> chunks = new ArrayList<>();
    int globalChunkIndex = 0;

    for (ExtractedPage page : pages) {
      String pageText = page.text();
      if (pageText == null || pageText.isBlank()) {
        continue;
      }

      for (String piece : splitIntoPieces(pageText, defaultChunkSize, defaultChunkOverlap)) {
        if (piece.length() >= MIN_CHUNK_SIZE) {
          chunks.add(
              DocumentChunk.nuevo(
                  documentId, documentName, page.pageNumber(), globalChunkIndex, piece));
          globalChunkIndex++;
        }
      }
    }
    return chunks;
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
          end = naturalBoundary;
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
