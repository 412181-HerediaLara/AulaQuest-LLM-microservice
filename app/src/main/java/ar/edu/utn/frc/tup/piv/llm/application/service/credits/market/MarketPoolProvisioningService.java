package ar.edu.utn.frc.tup.piv.llm.application.service.credits.market;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditProvenancePort.Scope;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingRequestPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketCapacityPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketChannelPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelCommands.PoolView;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/** Human side of B8 (PROPUESTO): the teacher of a MANAGED cohort sets aside
 * part of the cohort's own credit capacity as the pool of one Mercado offer
 * and fixes its package. It only composes the existing B7 commands
 * ({@code configureCap} and {@code bindPackage}); it creates no credits.
 * Provisioning again returns the same pool: the package never changes and
 * the pool is never resized here, since B7 has no agreed commercial reduction. */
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
    UUID pool = channel.directPool(scope, offer).orElseGet(() -> market.configureCap(new MarketCapacityPort.Cap(
        context, offer, DIRECT_PURCHASE, packageUsd.multiply(BigDecimal.valueOf(packages)), 0)));
    var bound = channel.packageCredits(scope, pool);
    if (bound.isEmpty()) {
      long version = market.inspect(scope, pool).version();
      market.bindPackage(new MarketCapacityPort.PackageBinding(packageContext(context), pool, offer, packageCredits,
          version));
    } else if (bound.get() != packageCredits) {
      throw new IllegalStateException("The offer already has a pool with another package");
    }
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
    try {
      return MarketChannelCommands.usd(packageCredits);
    } catch (MarketChannelException invalid) {
      throw new IllegalArgumentException("Invalid package", invalid);
    }
  }

  /** The package binding is its own journal command: it gets a key derived
   * from the request's, so a retry with the same key replays both commands.
   * @param context request context
   * @return the same author and evidence with the derived key */
  private static FundingRequestPort.Context packageContext(FundingRequestPort.Context context) {
    UUID key = UUID.nameUUIDFromBytes(("market-pool-package:" + context.key()).getBytes(StandardCharsets.UTF_8));
    return new FundingRequestPort.Context(context.checkpoint(), context.actor(), key);
  }
}
