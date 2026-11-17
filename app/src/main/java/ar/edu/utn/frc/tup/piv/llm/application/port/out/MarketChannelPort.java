package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** B8 reads and technical closure over the B7 market tables. It never
 * creates a pool or a financing source: both stay human G03 commands. */
public interface MarketChannelPort {
  /** @param scope organization and cohort
   * @return whether the cohort is managed within the organization */
  boolean managed(CreditProvenancePort.Scope scope);

  /** @param scope organization and cohort
   * @param offer offer reference bound when G03 provisioned the pool
   * @return the direct-purchase pool for that offer, if provisioned */
  Optional<UUID> directPool(CreditProvenancePort.Scope scope, String offer);

  /** @param scope organization and cohort
   * @param pool capacity pool
   * @return the offer reference the pool was provisioned for */
  Optional<String> offer(CreditProvenancePort.Scope scope, UUID pool);

  /** @param scope organization and cohort
   * @param pool existing pool
   * @return G03-authorized package, empty for legacy pools */
  Optional<Long> packageCredits(CreditProvenancePort.Scope scope, UUID pool);

  /** @param organization signed caller organization
   * @param caller technical caller that owns the order identity
   * @param reference commercial order reference
   * @return the durable order and its delivered position */
  Optional<OrderView> order(UUID organization, String caller, String reference);

  /** @param scope authorized institutional scope
   * @param reference commercial order reference
   * @return unambiguous durable owner of a direct purchase */
  Optional<String> directOrderOwner(CreditProvenancePort.Scope scope, String reference);

  /** Teacher read: one page of the cohort's pools, open ones first.
   * @param scope verified organization and cohort
   * @param limit page size
   * @param offset pools to skip
   * @return pools with the same positions the M2M read reports */
  List<PoolListing> pools(CreditProvenancePort.Scope scope, int limit, int offset);

  /** @param scope verified organization and cohort
   * @return number of pools of the cohort, for paging */
  long poolCount(CreditProvenancePort.Scope scope);

  /** @param scope verified organization and cohort
   * @param pool capacity pool
   * @return the pool, if it belongs to that organization and cohort */
  Optional<PoolListing> pool(CreditProvenancePort.Scope scope, UUID pool);

  /** @param snapshot state, version and positions, as inspect reports them
   * @param offer offer reference the pool was provisioned for
   * @param kind DIRECT or AUCTION
   * @param packageCredits immutable package, null for a legacy pool */
  record PoolListing(MarketCapacityPort.CapSnapshot snapshot, String offer, String kind, Long packageCredits) { }

  /** Stops new reservations; releases only free, active capacity.
   * @param request authorized technical closure request
   * @return released capacity and whether commitments remain */
  Closure requestClosure(CloseRequest request);

  // reservation: B7 order id; pool, student and amountUsd are immutable
  // terms; state is the durable B7 state; position is zero until delivery.
  record OrderView(UUID reservation, UUID cohort, UUID pool, UUID student, BigDecimal amountUsd, String state,
      long version, Position position) { }

  // Current position of the rights one order delivered (not a snapshot):
  // applied = consumed or applied to prior debt, reserved = held by
  // in-flight AI operations, remaining = protected and still usable.
  record Position(BigDecimal deliveredUsd, BigDecimal appliedUsd, BigDecimal reservedUsd, BigDecimal remainingUsd,
      boolean restricted, BigDecimal withdrawnUsd) { }

  /** @param scope organization and cohort
   * @param caller technical caller and correlation
   * @param pool capacity pool */
  record CloseRequest(CreditProvenancePort.Scope scope, CallerIdentity caller, UUID pool) {
    /** Requires a technical, correlated caller. */
    public CloseRequest {
      Objects.requireNonNull(scope, "scope");
      Objects.requireNonNull(caller, "caller");
      Objects.requireNonNull(pool, "pool");
      if (caller.user() || caller.delegatedUserId() != null || caller.requestId() == null || caller.traceparent() == null) {
        throw new IllegalArgumentException("Technical correlated caller required");
      }
    }
  }

  /** @param releasedUsd capacity this request returned to the cohort
   * @param pending whether reservations still hold capacity */
  record Closure(BigDecimal releasedUsd, boolean pending) { }
}
