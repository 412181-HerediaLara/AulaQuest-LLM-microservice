package ar.edu.utn.frc.tup.piv.llm.application.service.credits.market;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditProvenancePort.Scope;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketCapacityPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketChannelPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.CreditPresentationPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionAmountException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;
import java.util.UUID;

/** Immutable B8 commands and results (PROPUESTO). Whole CREDITS_V1
 * credits travel on the wire; exact USD stays inside the B7 core. */
public final class MarketChannelCommands {
  /** B7 reference bound for offers and orders. */
  private static final int MAX_REFERENCE = MarketCapacityPort.MAX_REFERENCE;

  private MarketChannelCommands() { }

  /** @param credits whole credits requested by the caller
   * @return exact USD amount for the B7 command */
  public static BigDecimal usd(long credits) {
    try {
      return new BigDecimal(CreditPresentationPolicy.usdForWholeCredits(Long.toString(credits)));
    } catch (InvalidConsumptionAmountException invalid) {
      throw new MarketChannelException(MarketChannelException.Code.INVALID_REQUEST, invalid);
    }
  }

  /** @param usd exact B7 amount
   * @return whole credits, rounded down so capacity is never overstated */
  public static long credits(BigDecimal usd) {
    return Long.parseLong(CreditPresentationPolicy.convert(usd, RoundingMode.DOWN).credits());
  }

  static String reference(String value) {
    if (value == null || value.isBlank() || value.length() > MAX_REFERENCE) {
      throw new MarketChannelException(MarketChannelException.Code.INVALID_REQUEST);
    }
    return value;
  }

  /** @param value Mercado positive Long in canonical decimal form
   * @return stable commercial identity */
  public static String offer(String value) {
    try {
      if (value == null || !value.matches("[1-9][0-9]{0,18}") || Long.parseLong(value) <= 0) {
        throw new MarketChannelException(MarketChannelException.Code.INVALID_REQUEST);
      }
      return value;
    } catch (NumberFormatException invalid) {
      throw new MarketChannelException(MarketChannelException.Code.INVALID_REQUEST, invalid);
    }
  }

  /** @param service approved technical identity
   * @param organization organization of the signed caller identity
   * @param requestId X-Request-Id
   * @param traceparent W3C trace context */
  public record Caller(String service, UUID organization, String requestId, String traceparent) {
    /** Requires the complete correlated technical identity. */
    public Caller {
      Objects.requireNonNull(service, "service");
      Objects.requireNonNull(organization, "organization");
      Objects.requireNonNull(requestId, "requestId");
      Objects.requireNonNull(traceparent, "traceparent");
    }

    /** @return B7 technical identity, never a human or delegated user */
    public CallerIdentity identity() {
      return new CallerIdentity(service, null, requestId, traceparent);
    }

    /** @param cohort requested cohort
     * @return tenant-bound scope */
    public Scope scope(UUID cohort) {
      return new Scope(organization, Objects.requireNonNull(cohort, "cohort"));
    }
  }

  /** @param cohort cohort of the offer
   * @param offer offer reference bound when G03 provisioned the pool
   * @param packageCredits fixed package size the offer sells */
  public record PoolLink(UUID cohort, String offer, long packageCredits) { }

  // order is the stable Mercado reference; pool comes from the link and
  // credits is the fixed package, immutable for the order.
  public record Reservation(UUID cohort, String order, String offer, UUID pool, UUID student, long credits) { }

  /** @param cohort buyer cohort
   * @param order stable commercial order reference
   * @param reservation reservation identity, when still known
   * @param hold declared Accounting hold: a pointer, never a proof */
  public record Settlement(UUID cohort, String order, UUID reservation, String hold) { }

  // closure is null unless the view answers a closure request;
  // packageCredits is zero unless the view answers a link.
  public record PoolView(UUID pool, String state, long version, MarketCapacityPort.CapAmounts amounts, long packageCredits,
      MarketChannelPort.Closure closure) {
    /** @return whole packages the pool can still reserve right now */
    public long packagesAvailable() {
      return packageCredits <= 0 ? 0 : credits(amounts.availableUsd()) / packageCredits;
    }
  }
}
