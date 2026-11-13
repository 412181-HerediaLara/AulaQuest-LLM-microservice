package ar.edu.utn.frc.tup.piv.llm.application.service.credits.market;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditProvenancePort.Scope;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingRequestPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketCapacityPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketChannelPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelCommands.PoolView;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/** Human side of B8 (PROPUESTO): the teacher of a MANAGED cohort sets aside
 * part of the cohort's own credit capacity as the pool of one Mercado offer
 * and fixes its package in the same B7 transaction. The original intent
 * can be replayed. The pool is never resized by this command. */
@Service
@ConditionalOnProperty(name = "llm.credits.market.enabled", havingValue = "true")
public class MarketPoolProvisioningService {
  /** Upper bound of packages per pool, far above a course's capacity. */
  static final long MAX_PACKAGES = 100_000;
  /** B8 v1 sells only direct purchases. */
  private static final String DIRECT_PURCHASE = "DIRECT_PURCHASE";
  /** B7 financial core. */
  private final MarketCapacityPort market;
  /** Tenant-bound pool reads. */
  private final MarketChannelPort channel;

  /** @param marketParam B7 financial core
   * @param channelParam tenant-bound pool reads */
  public MarketPoolProvisioningService(MarketCapacityPort marketParam, MarketChannelPort channelParam) {
    market = marketParam;
    channel = channelParam;
  }

  // Invalid input: IllegalArgumentException. Cohort not MANAGED, short capacity
  // or another package for the offer: IllegalStateException.
  /** @param context authorized teacher, cohort, evidence and idempotency key
   * @param offerReference Mercado offer id in canonical decimal form
   * @param packageCredits whole credits of the one package each order buys
   * @param packages packages the pool can sell
   * @return the pool and the packages it can still reserve */
  public PoolView provision(FundingRequestPort.Context context, String offerReference, long packageCredits,
      long packages) {
    String offer = offer(offerReference);
    BigDecimal packageUsd = usd(packageCredits);
    if (packages <= 0 || packages > MAX_PACKAGES) {
      throw new IllegalArgumentException("Invalid package count");
    }
    Scope scope = context.checkpoint().scope();
    if (!channel.managed(scope)) {
      throw new IllegalStateException("Cohort credit economy is not MANAGED");
    }
    UUID pool = market.provisionCap(new MarketCapacityPort.Cap(context, offer, DIRECT_PURCHASE,
        packageUsd.multiply(BigDecimal.valueOf(packages)), 0), packageCredits);
    var snapshot = market.inspect(scope, pool);
    return new PoolView(pool, snapshot.state(), snapshot.version(), snapshot.amounts(), packageCredits, null);
  }

  private static String offer(String value) {
    try {
      return MarketChannelCommands.offer(value);
    } catch (MarketChannelException invalid) {
      throw new IllegalArgumentException("Invalid offer reference", invalid);
    }
  }

  private static BigDecimal usd(long packageCredits) {
    if (packageCredits > Integer.MAX_VALUE) {
      throw new IllegalArgumentException("Package exceeds the Accounting quantity limit");
    }
    try {
      return MarketChannelCommands.usd(packageCredits);
    } catch (MarketChannelException invalid) {
      throw new IllegalArgumentException("Invalid package", invalid);
    }
  }

}
