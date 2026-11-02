package ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.credits;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Function;

// Rule shared by consumption and restitution: walk the attributed segments
// in their durable order and take from each the smaller of what is still
// required and what the segment can give. Capacity is read lazily, after
// the previous draws were persisted: a later segment of the same lot may
// already be reduced. The caller persists every draw.
/** Ordered drawdown of attributed segments. */
public final class CreditDrawdown {
  private CreditDrawdown() { }

  /** @param segments segments in their durable order
   * @param requested amount still to attribute
   * @param capacity what a segment can give now; zero skips it
   * @param draw persists the amount taken from a segment
   * @param <T> segment type
   * @return what no segment covered, for the next stage */
  public static <T> BigDecimal drain(Iterable<T> segments, BigDecimal requested,
      Function<T, BigDecimal> capacity, BiConsumer<T, BigDecimal> draw) {
    Objects.requireNonNull(capacity, "capacity");
    Objects.requireNonNull(draw, "draw");
    BigDecimal remaining = Objects.requireNonNull(requested, "requested");
    for (T segment : segments) {
      if (remaining.signum() == 0) {
        break;
      }
      BigDecimal amount = remaining.min(capacity.apply(segment));
      if (amount.signum() == 0) {
        continue;
      }
      draw.accept(segment, amount);
      remaining = remaining.subtract(amount);
    }
    return remaining;
  }

  // Restitution must find every unit it returns: a remainder means the
  // evidence and the attribution diverged, never that a segment may be
  // invented.
  /** @param segments segments in their durable order
   * @param requested exact amount to return
   * @param capacity what a segment can give now
   * @param draw persists the amount taken from a segment
   * @param <T> segment type */
  public static <T> void drainExactly(Iterable<T> segments, BigDecimal requested,
      Function<T, BigDecimal> capacity, BiConsumer<T, BigDecimal> draw) {
    if (drain(segments, requested, capacity, draw).signum() > 0) {
      throw new EconomicFailure(EconomicFailure.Reason.INVALID_EVIDENCE);
    }
  }
}
