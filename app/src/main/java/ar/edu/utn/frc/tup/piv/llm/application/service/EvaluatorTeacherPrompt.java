package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ApprovedEvaluatorPromptPort;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Instrucciones docentes para la evaluación real: la misma sección que usa
 * la calibración, que se pide solo si esa calibración las usó. Sin puerto no
 * lee nada. */
final class EvaluatorTeacherPrompt {
  /** Instrucciones por versión de rúbrica; null no agrega nada. */
  private final ApprovedEvaluatorPromptPort prompts;

  /** @param promptsParam prompt aprobado por versión; null no lo agrega */
  EvaluatorTeacherPrompt(ApprovedEvaluatorPromptPort promptsParam) {
    this.prompts = promptsParam;
  }

  /** @param versionId versión de rúbrica aplicada al intento
   * @return su prompt aprobado, o vacío si no hay o no hay puerto */
  String of(UUID versionId) {
    return prompts == null ? "" : prompts.approvedPromptOf(versionId).orElse("");
  }

  /** @param teacherPrompt prompt aprobado; vacío si no hay
   * @param skillInstructions directivas de skills que entraron en el prompt
   * @return textos internos que las justificaciones no pueden copiar */
  static List<String> sensitive(String teacherPrompt, List<String> skillInstructions) {
    List<String> texts = new ArrayList<>(skillInstructions);
    if (!teacherPrompt.isBlank()) {
      texts.add(teacherPrompt);
    }
    return texts;
  }
}
