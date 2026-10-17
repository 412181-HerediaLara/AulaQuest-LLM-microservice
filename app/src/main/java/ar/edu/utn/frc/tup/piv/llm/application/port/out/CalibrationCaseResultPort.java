package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationCaseResultData;

/** Persists the computed result of a calibration case. */
public interface CalibrationCaseResultPort {
  /** @param result computed case result to persist */
  void record(CalibrationCaseResultData result);
}
