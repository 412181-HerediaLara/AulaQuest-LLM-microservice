package ar.edu.utn.frc.tup.piv.llm.domain.calibration;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

/** Weighted criterion; zero is valid in V51 overlays, negatives are not.
 * @param id identifier
 * @param dimensionKey dimension key
 * @param key criterion key
 * @param weight percentage weight
 * @param origin origin layer
 */
public record Subcriterion(UUID id, String dimensionKey, String key, BigDecimal weight, String origin) {
  /** Maximum percentage weight. */
  private static final int MAX_WEIGHT = 100;
  /** Validates the V51 effective weight range. */
  public Subcriterion {
    Objects.requireNonNull(id); Objects.requireNonNull(dimensionKey); Objects.requireNonNull(key);
    Objects.requireNonNull(weight); Objects.requireNonNull(origin);
    if (weight.signum() < 0 || weight.compareTo(BigDecimal.valueOf(MAX_WEIGHT)) > 0) {
      throw new IllegalArgumentException("weight must be between 0 and 100");
    }
  }
}
