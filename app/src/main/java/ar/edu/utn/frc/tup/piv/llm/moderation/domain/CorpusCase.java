package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.util.List;
import java.util.UUID;

/** @param id identificador; {@code null} si todavía no se guardó
 * @param caseRef referencia legible: c-001, g-001...
 * @param dataset set al que pertenece
 * @param candidate mensaje a clasificar
 * @param context hasta tres mensajes de contexto
 * @param label etiquetado del caso */
public record CorpusCase(
    UUID id,
    String caseRef,
    CorpusDataset dataset,
    String candidate,
    List<CorpusContextMessage> context,
    Label label) {

  /** @param category categoría del corpus
   * @param severity severidad esperada
   * @param block si debe bloquearse
   * @param doubtful si el etiquetado es dudoso
   * @param notes notas del etiquetador, puede ser {@code null}
   * @param secondAnnotation etiqueta del segundo anotador, solo lectura */
  public record Label(
      String category,
      ModerationSeverity severity,
      boolean block,
      boolean doubtful,
      String notes,
      ModerationSeverity secondAnnotation) {
  }
}
