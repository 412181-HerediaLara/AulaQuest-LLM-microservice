package ar.edu.utn.frc.tup.piv.llm.domain.evaluation;

import java.util.Map;
import java.util.Set;

/** Pure transition rules for calibration activation lifecycle. */
public final class CalibrationActivationStateMachine {
  /** Domain transition table. */
  private final Map<String, Set<String>> transitions;

  /** @return standard activation transition table */
  public static CalibrationActivationStateMachine standard() {
    return new CalibrationActivationStateMachine(Map.of(
        "ACTIVE", Set.of("SUPERSEDED", "SUSPENDED_RECALIBRATION_REQUIRED", "SUSPENDED_SECURITY"),
        "SUPERSEDED", Set.of(),
        "SUSPENDED_RECALIBRATION_REQUIRED", Set.of("ACTIVE", "SUSPENDED_SECURITY"),
        "SUSPENDED_SECURITY", Set.of()));
  }

  /** @param transitionsParam domain transition table */
  public CalibrationActivationStateMachine(Map<String, Set<String>> transitionsParam) {
    this.transitions = Map.copyOf(transitionsParam);
  }

  /** Returns whether a lifecycle transition is allowed.
   * @param current current activation state
   * @param next requested activation state
   * @return true when the transition is in the domain transition table
   */
  public boolean allows(String current, String next) {
    return current != null && next != null && transitions.getOrDefault(current, Set.of()).contains(next);
  }
}
