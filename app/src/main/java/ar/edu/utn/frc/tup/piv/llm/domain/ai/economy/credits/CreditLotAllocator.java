package ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.credits;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicMoney;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Pure selection; caller locks and persists fragments. */
public final class CreditLotAllocator {
  /** Original economic age, followed by durable database sequences. */
  private static final Comparator<Lot> FIFO = Comparator.comparing(Lot::fundedAt)
      .thenComparingLong(Lot::fundingSequence).thenComparingLong(Lot::lotSequence).thenComparing(Lot::id);

  private CreditLotAllocator() { }

  /** @param lots consistent free-capacity snapshot
   * @param requested exact amount to reserve
   * @return immutable all-or-nothing FIFO selection */
  public static List<Fragment> reserve(List<Lot> lots, BigDecimal requested) {
    return select(lots, requested, FIFO);
  }

  /** @param lots free institutional lots only
   * @param requested exact withdrawal
   * @return newest free lots first, preserving original age */
  public static List<Fragment> withdraw(List<Lot> lots, BigDecimal requested) {
    return select(lots, requested, FIFO.reversed());
  }

  private static List<Fragment> select(List<Lot> lots, BigDecimal requested, Comparator<Lot> order) {
    BigDecimal remaining = EconomicMoney.nonNegative(requested);
    var identities = new HashSet<UUID>();
    List<Lot> snapshot = List.copyOf(lots);
    for (Lot lot : snapshot) {
      if (!identities.add(lot.id())) {
        throw new IllegalArgumentException("Duplicate lot identity");
      }
    }
    List<Fragment> fragments = new ArrayList<>();
    for (Lot lot : snapshot.stream().filter(Lot::active).sorted(order).toList()) {
      if (remaining.signum() == 0) {
        break;
      }
      BigDecimal selected = lot.freeUsd().min(remaining);
      if (selected.signum() > 0) {
        fragments.add(new Fragment(lot.id(), selected));
        remaining = remaining.subtract(selected);
      }
    }
    if (remaining.signum() > 0) {
      throw new IllegalArgumentException("Insufficient usable lot capacity");
    }
    return List.copyOf(fragments);
  }

  /** @param id lot identity
   * @param fundedAt original economic age, not transfer time
   * @param fundingSequence database funding sequence
   * @param lotSequence database lot sequence
   * @param freeUsd free capacity after reservations
   * @param active whether backing permits new reservations */
  public record Lot(UUID id, Instant fundedAt, long fundingSequence, long lotSequence, BigDecimal freeUsd, boolean active) {
    /** Validates the snapshot without changing its economic identity. */
    public Lot {
      Objects.requireNonNull(id, "id");
      Objects.requireNonNull(fundedAt, "fundedAt");
      freeUsd = EconomicMoney.nonNegative(freeUsd);
      if (fundingSequence < 0 || lotSequence < 0) {
        throw new IllegalArgumentException("Invalid durable sequence");
      }
    }
  }

  /** @param lotId selected lot
   * @param amountUsd positive reserved amount */
  public record Fragment(UUID lotId, BigDecimal amountUsd) {
    /** Rejects invalid persisted fragments. */
    public Fragment {
      Objects.requireNonNull(lotId, "lotId");
      amountUsd = EconomicMoney.nonNegative(amountUsd);
      if (amountUsd.signum() == 0) {
        throw new IllegalArgumentException("Empty reservation fragment");
      }
    }
  }
}
