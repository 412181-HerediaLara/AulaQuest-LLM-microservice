package ar.edu.utn.frc.tup.piv.llm.domain.calibration;

import java.util.Objects;
import java.util.UUID;

/** Auditable conflict during baseline rebase.
 * @param id identifier
 * @param overlayId overlay identifier
 * @param key conflict key
 * @param classification classification
 * @param resolution optional resolution
 */
public record RebaseConflict(UUID id, UUID overlayId, String key, String classification,
    String resolution) {
  /** Validates conflict identity. */
  public RebaseConflict {
    Objects.requireNonNull(id);
    Objects.requireNonNull(overlayId);
    Objects.requireNonNull(key);
    Objects.requireNonNull(classification);
  }
}
