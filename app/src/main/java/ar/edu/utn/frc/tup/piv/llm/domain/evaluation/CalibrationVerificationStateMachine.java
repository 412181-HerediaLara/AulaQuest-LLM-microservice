package ar.edu.utn.frc.tup.piv.llm.domain.evaluation;

import java.util.Map;
import java.util.Set;

/** Pure transition rules for calibration verification lifecycle. */
public final class CalibrationVerificationStateMachine {
  /** Domain transition table. */
  private final Map<String, Set<String>> transitions;

  /** @return standard verification transition table */
  public static CalibrationVerificationStateMachine standard() {
    return new CalibrationVerificationStateMachine(Map.of(
        "QUEUED", Set.of("RUNNING"),
        "RUNNING", Set.of("PASSED", "FAILED_TOLERANCE", "FAILED_OPERATIONAL"),
        "PASSED", Set.of(), "FAILED_TOLERANCE", Set.of(), "FAILED_OPERATIONAL", Set.of()));
  }

  /** @param transitionsParam domain transition table */
  public CalibrationVerificationStateMachine(Map<String, Set<String>> transitionsParam) {
    this.transitions = Map.copyOf(transitionsParam);
  }

  /** Returns whether a verification transition is allowed.
   * @param current current verification state
   * @param next requested verification state
   * @return true when the transition is in the domain transition table
   */
  public boolean allows(String current, String next) {
    return current != null && next != null && transitions.getOrDefault(current, Set.of()).contains(next);
  }
}
