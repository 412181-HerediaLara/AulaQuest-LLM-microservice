package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.UUID;

/** Operations for closing a calibration run after quota rejection. */
public interface CalibrationRunFailurePort {
  /** @param runId failed calibration run
   * @param code stable failure code
   * @param detail safe failure detail */
  void fail(UUID runId, String code, String detail);

  /** @param runId run whose stability group must be refreshed */
  void refreshStability(UUID runId);
}
