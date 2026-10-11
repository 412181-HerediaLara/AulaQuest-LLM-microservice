package ar.edu.utn.frc.tup.piv.llm.moderation.application.dto;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusContextMessage;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity;
import java.util.List;
import java.util.UUID;

/** Edición de un caso: solo cambian los campos que no son {@code null}.
 * @param id caso a editar
 * @param candidate mensaje nuevo
 * @param context contexto nuevo
 * @param label etiquetado nuevo, campo por campo
 * @param change motivo y ADMIN que lo pide */
public record UpdateCorpusCaseCommand(
    UUID id,
    String candidate,
    List<CorpusContextMessage> context,
    LabelPatch label,
    ChangeContext change) {

  /** Campos del etiquetado que se quieren cambiar.
   * @param category categoría nueva
   * @param severity severidad nueva
   * @param block bloqueo nuevo
   * @param doubtful dudoso nuevo
   * @param notes notas nuevas */
  public record LabelPatch(
      String category,
      ModerationSeverity severity,
      Boolean block,
      Boolean doubtful,
      String notes) {
  }
}
