package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluatorSkillDirective;
import java.util.List;
import java.util.UUID;

/** Reads active evaluator skill directives for a course. */
public interface EvaluatorSkillDirectivePort {
  /** @param courseId course whose active directives are requested
   * @return active directives in configured order */
  List<EvaluatorSkillDirective> findActiveDirectives(UUID courseId);
}
