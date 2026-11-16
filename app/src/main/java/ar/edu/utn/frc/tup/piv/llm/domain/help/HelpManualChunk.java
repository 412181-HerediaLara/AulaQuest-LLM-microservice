package ar.edu.utn.frc.tup.piv.llm.domain.help;

import java.util.Objects;
import java.util.UUID;

// Bloque de una funcionalidad de un manual, con su embedding (null antes de
// indexar). pageNumber es 1-based en PDF y 0 en Markdown (sin páginas);
// chunkIndex es secuencial en el manual.
public record HelpManualChunk(
    UUID id,
    UUID manualId,
    int pageNumber,
    int chunkIndex,
    String content,
    HelpSectionRef section,
    float[] embedding) {

  /** Primera página válida: 1-based en PDF; 0 = sin página (manual Markdown). */
  private static final int MIN_PAGE = 0;

  /**
   * Valida invariantes defensivas del fragmento de manual.
   */
  public HelpManualChunk {
    Objects.requireNonNull(manualId, "manualId es obligatorio");
    Objects.requireNonNull(content, "content es obligatorio");
    Objects.requireNonNull(section, "section es obligatoria");
    if (pageNumber < MIN_PAGE) {
      throw new IllegalArgumentException("pageNumber debe ser >= 0");
    }
    if (chunkIndex < 0) {
      throw new IllegalArgumentException("chunkIndex debe ser >= 0");
    }
  }

  /**
   * Crea una copia del fragmento asignando el vector de embedding calculado.
   *
   * @param vector embedding vectorizado
   * @return fragmento con embedding
   */
  public HelpManualChunk withEmbedding(float... vector) {
    return new HelpManualChunk(id, manualId, pageNumber, chunkIndex, content, section, vector);
  }
}
