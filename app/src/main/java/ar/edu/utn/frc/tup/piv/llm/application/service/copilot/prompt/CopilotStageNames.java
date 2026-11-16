package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.prompt;

import java.util.Set;

/** Nombres de etapa válidos del copiloto (diseno-copiloto-k1.md §5). Es la misma lista que el enum
 * {@code CopilotStage}, que otro worker crea en {@code domain/copilot}. Cuando exista el enum, esta clase
 * se borra y sus usos pasan a {@code CopilotStage.valueOf}. */
final class CopilotStageNames {

  /** Nombres permitidos, en el mismo orden del enum. */
  static final Set<String> ALL = Set.of(
      "SCOPE", "FOCUS", "CRITERIA", "SKILLS", "CASES", "REHEARSAL", "SUMMARY", "DONE", "ABANDONED");

  private CopilotStageNames() {
  }

  /** @param name nombre de etapa a validar; puede ser null
   * @return si el nombre es una etapa del copiloto */
  static boolean valid(String name) {
    return name != null && ALL.contains(name);
  }
}
