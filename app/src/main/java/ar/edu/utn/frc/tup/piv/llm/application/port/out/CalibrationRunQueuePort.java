package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.Optional;
import java.util.UUID;

/** Reclama la siguiente corrida de calibración pendiente. */
public interface CalibrationRunQueuePort {
  /** Claims the next queued run identifier.
   * @return claimed identifier when available */
  Optional<UUID> claimNextQueuedRunId();
}
