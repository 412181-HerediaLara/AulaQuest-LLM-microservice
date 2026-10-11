package ar.edu.utn.frc.tup.piv.llm.moderation.application.dto;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusContextMessage;
import java.util.List;

/** Alta de un caso en el set de calibración.
 * @param candidate mensaje a clasificar
 * @param context mensajes de contexto
 * @param label categoría, severidad y notas del caso
 * @param change motivo y ADMIN que lo pide */
public record CreateCorpusCaseCommand(
    String candidate,
    List<CorpusContextMessage> context,
    CorpusCase.Label label,
    ChangeContext change) {
}
