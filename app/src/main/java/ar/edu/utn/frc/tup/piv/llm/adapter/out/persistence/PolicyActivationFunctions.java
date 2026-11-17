package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.Locale;

/** Activation functions governed by a policy function: only its own (the
 * agent has its own policy since V276, the tutor's no longer covers it). */
final class PolicyActivationFunctions {
  private PolicyActivationFunctions() { }

  static String[] forPolicy(ModelFunction function) {
    String primary = function == ModelFunction.OPEN_ANSWER_GRADER
        ? "evaluator" : function.name().toLowerCase(Locale.ROOT);
    return new String[] {primary, primary};
  }
}
