package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluatorSkillDirective;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Reads active evaluator skill directives for a course. */
public interface EvaluatorSkillDirectivePort {
  /** @param courseId course whose active directives are requested
   * @return active directives in configured order */
  List<EvaluatorSkillDirective> findActiveDirectives(UUID courseId);

  /** Directivas de la foto de la misma corrida que rige la rúbrica del
   * intento. Vacío si esa corrida no tiene foto: se usan los adjuntos del
   * curso.
   * @param courseId curso del intento
   * @param challengeId desafío del intento; null si es de curso
   * @return las directivas de la foto, en orden de ejecución, o vacío */
  default Optional<List<EvaluatorSkillDirective>> findGovernedDirectives(
      UUID courseId, UUID challengeId) {
    return Optional.empty();
  }
}
