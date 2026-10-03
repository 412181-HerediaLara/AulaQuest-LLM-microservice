package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.List;

/** Aísla la responsabilidad de descartar fragmentos basura. Sin estado: cada
 * llamada recibe el tamaño mínimo que debe cumplir el fragmento. */
public record ChunkSanitizer() {
  /** Filtra los fragmentos que no cumplen con la longitud mínima o son puro ruido.
   * @param chunks lista original de fragmentos
   * @param minSize tamaño mínimo aceptable
   * @return nueva lista de fragmentos válidos */
  public List<DocumentChunk> sanitize(List<DocumentChunk> chunks, int minSize) {
    if (chunks == null) {
      return List.of();
    }
    return chunks.stream()
        .filter(c -> c.contentText() != null && !c.contentText().isBlank())
        .filter(c -> c.contentText().length() >= minSize)
        .toList();
  }
}
