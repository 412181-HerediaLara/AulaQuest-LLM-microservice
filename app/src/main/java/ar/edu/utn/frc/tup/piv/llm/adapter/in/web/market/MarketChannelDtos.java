package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.market;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketChannelPort.OrderView;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelCommands;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelCommands.PoolView;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.CreditPresentationPolicy;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import java.util.UUID;

/** Candidate v1 wire records (PROPUESTO, NO APROBADO): snake_case,
 * separate from application records, whole credits, never coins. */
public final class MarketChannelDtos {
  /** Tenant field. */
  private static final String ORGANIZATION = "organization_id";
  /** Cohort field. */
  private static final String COHORT = "cohort_id";
  /** Offer field. */
  private static final String OFFER = "offer_id";
  /** Pool field. */
  private static final String POOL_FIELD = "capacity_pool_id";
  /** Quantity field. */
  private static final String CREDITS = "credits_quantity";
  /** Reservation field. */
  private static final String RESERVATION = "reservation_id";
  /** Delivered state. */
  private static final String DELIVERED = "DELIVERED";

  private MarketChannelDtos() { }

  /** @param view application pool view
   * @return wire projection */
  public static PoolResponse pool(PoolView view) {
    var amounts = view.amounts();
    boolean linking = view.packageCredits() > 0;
    var closure = view.closure();
    return new PoolResponse(MarketCreditChannelController.CONTRACT, view.pool(), view.state(), view.version(),
        CreditPresentationPolicy.VERSION, MarketChannelCommands.credits(amounts.allocatedUsd()),
        MarketChannelCommands.credits(amounts.availableUsd()), MarketChannelCommands.credits(amounts.reservedUsd()),
        MarketChannelCommands.credits(amounts.frozenUsd()), MarketChannelCommands.credits(amounts.deliveredUsd()),
        linking ? view.packageCredits() : null, linking ? view.packagesAvailable() : null,
        closure == null ? null : MarketChannelCommands.credits(closure.releasedUsd()),
        closure == null ? null : closure.pending());
  }

  /** @param organization signed tenant
   * @param order commercial order reference
   * @param view application order view
   * @return wire projection */
  public static OrderResponse order(UUID organization, String order, OrderView view) {
    boolean delivered = DELIVERED.equals(view.state());
    var position = view.position();
    return new OrderResponse(MarketCreditChannelController.CONTRACT, order, view.reservation(), view.pool(), organization,
        view.cohort(), view.student(), MarketChannelCommands.credits(view.amountUsd()), view.state(),
        delivered ? DELIVERED : "NOT_DELIVERED", "REJECTED".equals(view.state()) ? "INSUFFICIENT_CAPACITY" : null,
        view.version(), delivered ? new Delivery(MarketChannelCommands.credits(position.deliveredUsd()),
            MarketChannelCommands.credits(position.appliedUsd()), MarketChannelCommands.credits(position.reservedUsd()),
            MarketChannelCommands.credits(position.remainingUsd()), position.restricted(),
            MarketChannelCommands.credits(position.withdrawnUsd())) : null);
  }

  /** @param organization declared tenant, equal to the signed one
   * @param cohort offer cohort
   * @param offer Mercado offer reference
   * @param credits fixed package size */
  public record LinkPoolRequest(@JsonProperty(ORGANIZATION) UUID organization, @JsonProperty(COHORT) UUID cohort,
      @JsonProperty(OFFER) String offer,
      @JsonProperty(CREDITS) @JsonDeserialize(using = WholeCreditsDeserializer.class) long credits) { }

  // Immutable order terms; the order_id travels in the path.
  public record ReserveRequest(@JsonProperty(ORGANIZATION) UUID organization, @JsonProperty(COHORT) UUID cohort,
      @JsonProperty(OFFER) String offer, @JsonProperty(POOL_FIELD) UUID pool,
      @JsonProperty("student_id") UUID student,
      @JsonProperty(CREDITS) @JsonDeserialize(using = WholeCreditsDeserializer.class) long credits) { }

  /** @param organization declared tenant, equal to the signed one
   * @param cohort buyer cohort
   * @param reservation reservation identity, optional when lost
   * @param hold Accounting hold; required to deliver, optional to cancel */
  public record SettlementRequest(@JsonProperty(ORGANIZATION) UUID organization, @JsonProperty(COHORT) UUID cohort,
      @JsonProperty(RESERVATION) UUID reservation, @JsonProperty("hold_id") String hold) { }

  /** @param organization declared tenant, equal to the signed one
   * @param cohort pool cohort */
  public record CloseRequest(@JsonProperty(ORGANIZATION) UUID organization, @JsonProperty(COHORT) UUID cohort) { }

  // state: OPEN, CLOSING (closure requested) or CLOSED (effective).
  // restricted = backing frozen or under review. package_* only answer a
  // link; released_credits and commitments_pending only answer a closure.
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record PoolResponse(@JsonProperty("contract_version") String contract, @JsonProperty(POOL_FIELD) UUID pool,
      String state, long version, @JsonProperty("credits_policy") String policy,
      @JsonProperty("allocated_credits") long allocated, @JsonProperty("available_credits") long available,
      @JsonProperty("reserved_credits") long reserved, @JsonProperty("restricted_credits") long restricted,
      @JsonProperty("delivered_credits") long delivered, @JsonProperty("package_credits") Long packageCredits,
      @JsonProperty("packages_available") Long packages, @JsonProperty("released_credits") Long released,
      @JsonProperty("commitments_pending") Boolean pending) { }

  // reservation_status: RESERVED, REJECTED, CANCELLED, DELIVERED or
  // RECONCILIATION_REQUIRED; delivery is present only once DELIVERED.
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record OrderResponse(@JsonProperty("contract_version") String contract, @JsonProperty("order_id") String order,
      @JsonProperty(RESERVATION) UUID reservation, @JsonProperty(POOL_FIELD) UUID pool,
      @JsonProperty(ORGANIZATION) UUID organization, @JsonProperty(COHORT) UUID cohort,
      @JsonProperty("student_id") UUID student, @JsonProperty(CREDITS) long credits,
      @JsonProperty("reservation_status") String reservationStatus, @JsonProperty("delivery_status") String deliveryStatus,
      @JsonProperty("rejection_code") String rejection, long version, Delivery delivery) { }

  // Current position, recomputed on every read (not a delivery snapshot):
  // applied = consumed or applied to debt the student already had,
  // in_use = held by in-flight AI operations, remaining = protected.
  public record Delivery(@JsonProperty("credits_delivered") long delivered, @JsonProperty("credits_applied") long applied,
      @JsonProperty("credits_in_use") long inUse, @JsonProperty("credits_remaining") long remaining,
      @JsonProperty("backing_restricted") boolean restricted,
      @JsonProperty("credits_withdrawn") long withdrawn) { }
}
