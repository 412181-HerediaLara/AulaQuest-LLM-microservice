package ar.edu.utn.frc.tup.piv.llm.application.service.credits.market;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditProvenancePort.Scope;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingRequestPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketCapacityPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketChannelPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketChannelPort.PoolListing;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelException.Code;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.IdempotencyConflictException;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionAmountException;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

// The same offer keeps the same pool: no new pool, no new offer, no
// rebinding, and earlier orders keep their identity and reservations. Every
// financial effect is the B7 replenishCap command; rejections are typed
// MarketChannelException codes shared by the teacher and Mercado routes.
/** B8 pool reads and replenishment, directly or relayed by Mercado. */
@Service
@ConditionalOnProperty(name = "llm.credits.market.enabled", havingValue = "true")
public class MarketPoolReplenishmentService {
  /** Default page of the teacher list. */
  public static final int DEFAULT_PAGE = 50;
  /** Largest page of the teacher list. */
  public static final int MAX_PAGE = 200;
  /** Only direct-purchase pools sell fixed packages. */
  private static final String DIRECT = "DIRECT";
  /** B7 financial core. */
  private final MarketCapacityPort market;
  /** Tenant-bound pool reads. */
  private final MarketChannelPort channel;

  /** @param marketParam B7 financial core
   * @param channelParam tenant-bound pool reads */
  public MarketPoolReplenishmentService(MarketCapacityPort marketParam, MarketChannelPort channelParam) {
    market = marketParam;
    channel = channelParam;
  }

  /** @param request who asks, for which pool and offer, and the positive increment
   * @return durable replenishment and the pool right after it */
  public Replenishment replenish(Request request) {
    String offer = MarketChannelCommands.offer(request.offer());
    if (request.additionalPackages() <= 0 || request.additionalPackages() > MarketCapacityPort.MAX_PACKAGES
        || request.expectedVersion() <= 0 || request.pool() == null) {
      throw new MarketChannelException(Code.INVALID_REQUEST);
    }
    Scope scope = request.context().checkpoint().scope();
    if (!channel.managed(scope)) {
      throw new MarketChannelException(Code.CONTEXT_NOT_FOUND);
    }
    PoolListing current = channel.pool(scope, request.pool())
        .filter(pool -> DIRECT.equals(pool.kind()))
        .orElseThrow(() -> new MarketChannelException(Code.CAPACITY_POOL_NOT_FOUND));
    if (current.packageCredits() == null) {
      throw new MarketChannelException(Code.PACKAGE_NOT_CONFIGURED);
    }
    if (request.packageCredits() != null && request.packageCredits().longValue() != current.packageCredits()) {
      throw new MarketChannelException(Code.PACKAGE_MISMATCH);
    }
    MarketCapacityPort.Replenishment command = command(request, offer, current.packageCredits());
    MarketCapacityPort.Replenished done;
    try {
      done = market.replenishCap(command);
    } catch (IdempotencyConflictException conflict) {
      throw new MarketChannelException(Code.IDEMPOTENCY_CONFLICT, conflict);
    }
    PoolListing after = channel.pool(scope, request.pool())
        .orElseThrow(() -> new MarketChannelException(Code.CAPACITY_POOL_NOT_FOUND));
    return new Replenishment(done, request.additionalPackages(), current.packageCredits(), offer, after);
  }

  // Client input only: the amount must fit the exact monetary bounds before
  // any write. Core invariants raised later are internal failures, not 400.
  private static MarketCapacityPort.Replenishment command(Request request, String offer, long packageCredits) {
    try {
      var command = new MarketCapacityPort.Replenishment(request.context(), request.caller(), request.pool(), offer,
          packageCredits, request.additionalPackages(), request.expectedVersion());
      if (command.amountUsd().signum() <= 0) {
        throw new MarketChannelException(Code.INVALID_REQUEST);
      }
      return command;
    } catch (InvalidConsumptionAmountException | IllegalArgumentException invalid) {
      throw new MarketChannelException(Code.INVALID_REQUEST, invalid);
    }
  }

  /** @param scope verified organization and cohort
   * @param limit page size, 1 to {@link #MAX_PAGE}
   * @param offset pools to skip, zero or more
   * @return one page of the cohort's pools */
  public Page pools(Scope scope, int limit, int offset) {
    if (limit < 1 || limit > MAX_PAGE || offset < 0) {
      throw new MarketChannelException(Code.INVALID_REQUEST);
    }
    return new Page(channel.pools(scope, limit, offset), channel.poolCount(scope), limit, offset);
  }

  /** @param scope verified organization and cohort
   * @param pool capacity pool
   * @return the pool, or 404 {@code capacity_pool_not_found} outside the cohort */
  public PoolListing pool(Scope scope, UUID pool) {
    return channel.pool(scope, pool).orElseThrow(() -> new MarketChannelException(Code.CAPACITY_POOL_NOT_FOUND));
  }

  // context: verified human (the teacher or the one Mercado relays), evidence
  // and key; caller: llm-service on the teacher route, the approved service
  // for Mercado; offer and packageCredits: what the caller believes the pool
  // sells (null package takes the pool's); additionalPackages: positive delta.
  public record Request(FundingRequestPort.Context context, String caller, UUID pool, String offer, Long packageCredits,
      long additionalPackages, long expectedVersion) { }

  /** @param result durable command, resulting version and exact capacity added
   * @param addedPackages packages added by this replenishment
   * @param packageCredits immutable package size
   * @param offer offer of the pool
   * @param pool positions right after the replenishment (or at the replay) */
  public record Replenishment(MarketCapacityPort.Replenished result, long addedPackages, long packageCredits, String offer,
      PoolListing pool) { }

  /** @param items pools of this page
   * @param total pools of the cohort
   * @param limit page size
   * @param offset pools skipped */
  public record Page(List<PoolListing> items, long total, int limit, int offset) { }
}
