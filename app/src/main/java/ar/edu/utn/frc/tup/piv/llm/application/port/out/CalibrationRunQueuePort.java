package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.Optional;
import java.util.UUID;

/** Reclama la siguiente corrida de calibración pendiente. */
public interface CalibrationRunQueuePort {
  /** Claims the next queued run identifier.
   * @return claimed identifier when available */
  Optional<UUID> claimNextQueuedRunId();

  /** Organization whose model and key a run uses: the run's own or, for a
   * platform run without course, the one of the model's key.
   * @param runId claimed run
   * @return the organization, or empty when none is known */
  Optional<UUID> organizationOfRun(UUID runId);
}
