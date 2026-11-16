package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.Locale;

/** Activation functions governed by a policy function. */
final class PolicyActivationFunctions {
  private PolicyActivationFunctions() { }

  static String[] forPolicy(ModelFunction function) {
    String primary = function == ModelFunction.OPEN_ANSWER_GRADER
        ? "evaluator" : function.name().toLowerCase(Locale.ROOT);
    return new String[] {primary, function == ModelFunction.TUTOR ? "agent" : primary};
  }
}
