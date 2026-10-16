package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.UUID;

/** Persists the reproducibility snapshot of a calibration run. */
public interface CalibrationReproducibilityPort {
  /** @param runId run to snapshot
   * @param parameters effective run parameters
   * @param prompt effective prompt */
  void snapshot(UUID runId, JsonNode parameters, String prompt);
}
