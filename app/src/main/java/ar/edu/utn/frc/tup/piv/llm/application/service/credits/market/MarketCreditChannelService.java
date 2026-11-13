package ar.edu.utn.frc.tup.piv.llm.application.service.credits.market;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditProvenancePort.Scope;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketCapacityPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingRequestPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketChannelPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketChannelPort.OrderView;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelCommands.Caller;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelCommands.PoolLink;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelCommands.PoolView;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelCommands.Reservation;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelCommands.Settlement;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelException.Code;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.IdempotencyConflictException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/** B8 Mercado channel over the B7 market core (PROPUESTO, off by
 * default). It adds no ledger: every financial effect is a B7
 * {@link MarketCapacityPort} command, and failures are reclassified
 * from durable state, never from exception text. */
@Service
@ConditionalOnProperty(name = "llm.credits.market.enabled", havingValue = "true")
public class MarketCreditChannelService {
  /** Only direct purchase belongs to B8 v1. */
  private static final String DIRECT_PURCHASE = "DIRECT_PURCHASE";
  /** Command namespace for paid closure. */
  private static final String CLOSE_UNDELIVERED = "CLOSE_UNDELIVERED";
  /** Durable delivered state. */
  private static final String DELIVERED = "DELIVERED";
  /** B7 financial core. */
  private final MarketCapacityPort market;
  /** Tenant-bound reads and technical closure. */
  private final MarketChannelPort channel;

  /** @param marketParam B7 financial core
   * @param channelParam B8 reads and closure request */
  public MarketCreditChannelService(MarketCapacityPort marketParam, MarketChannelPort channelParam) {
    market = marketParam;
    channel = channelParam;
  }

  /** Operation 1: links an offer to a pool G03 already provisioned.
   * @param caller approved technical caller
   * @param link offer, cohort and package size
   * @return pool state and whole packages it can still reserve */
  public PoolView link(Caller caller, PoolLink link) {
    MarketChannelCommands.usd(link.packageCredits());
    Scope scope = managed(caller, link.cohort());
    UUID pool = channel.directPool(scope, MarketChannelCommands.offer(link.offer()))
        .orElseThrow(() -> new MarketChannelException(Code.CAPACITY_POOL_NOT_FOUND));
    long authorized = channel.packageCredits(scope, pool)
        .orElseThrow(() -> new MarketChannelException(Code.PACKAGE_NOT_CONFIGURED));
    if (authorized != link.packageCredits()) {
      throw new MarketChannelException(Code.PACKAGE_MISMATCH);
    }
    return view(scope, pool, authorized, null);
  }

  /** Operation 2.
   * @param caller approved technical caller
   * @param cohort pool cohort
   * @param pool capacity pool
   * @return pool state and amounts of this cohort only */
  public PoolView pool(Caller caller, UUID cohort, UUID pool) {
    return view(managed(caller, cohort), pool, 0, null);
  }

  /** Operation 3: atomic, durable reservation for a stable order.
   * @param caller approved technical caller
   * @param reservation immutable order terms
   * @return durable order, RESERVED or REJECTED */
  public OrderView reserve(Caller caller, Reservation reservation) {
    if (reservation.student() == null || reservation.pool() == null) {
      throw new MarketChannelException(Code.INVALID_REQUEST);
    }
    BigDecimal amount = MarketChannelCommands.usd(reservation.credits());
    String reference = MarketChannelCommands.reference(reservation.order());
    Scope scope = managed(caller, reservation.cohort());
    String offer = MarketChannelCommands.offer(reservation.offer());
    var known = channel.order(caller.organization(), caller.service(), reference);
    if (known.isPresent()) {
      var replay = sameTerms(known.get(), reservation, amount);
      if (channel.offer(scope, replay.pool()).filter(offer::equals).isEmpty()) {
        throw new MarketChannelException(Code.IDEMPOTENCY_CONFLICT);
      }
      return replay;
    }
    UUID pool = channel.directPool(scope, offer)
        .filter(value -> value.equals(reservation.pool()))
        .orElseThrow(() -> new MarketChannelException(Code.CAPACITY_POOL_NOT_FOUND));
    var order = new MarketCapacityPort.Order(scope, caller.identity(), key("RESERVE", reference), pool, reference,
        reservation.student(), DIRECT_PURCHASE, amount, MarketEvidence.RESERVATION);
    try {
      market.reserve(order);
    } catch (IdempotencyConflictException conflict) {
      throw new MarketChannelException(Code.IDEMPOTENCY_CONFLICT, conflict);
    } catch (IllegalStateException rejected) {
      var raced = channel.order(caller.organization(), caller.service(), reference);
      if (raced.isPresent()) {
        return sameTerms(raced.get(), reservation, amount);
      }
      throw new MarketChannelException("OPEN".equals(market.inspect(scope, pool).state())
          ? Code.ORDER_STATE_CONFLICT : Code.CAPACITY_POOL_CLOSED, rejected);
    }
    return find(caller, reservation.cohort(), reference);
  }

  /** Operation 4: recovery by order, even after a lost response.
   * @param caller approved technical caller
   * @param cohort bound cohort
   * @param order commercial order reference
   * @return durable order and delivered position */
  public OrderView order(Caller caller, UUID cohort, String order) {
    managed(caller, cohort);
    return find(caller, cohort, MarketChannelCommands.reference(order));
  }

  /** @param caller verified technical caller
   * @param cohort optional asserted cohort
   * @param reference stable Mercado order
   * @param hold Accounting hold
   * @param cause closure reason
   * @return durable disposition */
  public MarketCapacityPort.Disposition closeUndelivered(Caller caller, UUID cohort, String reference, String hold, String cause) {
    var order = dispositionOrder(caller, cohort, reference, hold, CLOSE_UNDELIVERED);
    return market.closeUndelivered(order, cause);
  }

  /** @param caller verified technical caller
   * @param cohort asserted cohort
   * @param reference stable Mercado order
   * @return existing terminal proof */
  public MarketCapacityPort.Disposition disposition(Caller caller, UUID cohort, String reference) {
    return market.disposition(dispositionOrder(caller, cohort, reference, null, CLOSE_UNDELIVERED))
        .orElseThrow(() -> new MarketChannelException(Code.ORDER_NOT_FOUND));
  }

  /** @param context authorized institutional decision
   * @param orderRef stable Mercado order
   * @param hold committed hold
   * @param cause withdrawal reason
   * @return terminal withdrawal proof */
  public MarketCapacityPort.Disposition withdraw(FundingRequestPort.Context context, String orderRef, String hold, String cause) {
    var checkpoint = context.checkpoint();
    String reference = MarketChannelCommands.reference(orderRef);
    String owner = channel.directOrderOwner(checkpoint.scope(), reference)
        .orElseThrow(() -> new MarketChannelException(Code.ORDER_NOT_FOUND));
    var caller = new Caller(owner, checkpoint.scope().organizationId(), checkpoint.requestId(), checkpoint.traceparent());
    var order = dispositionOrder(caller, checkpoint.scope().courseCohortId(), reference, hold, "WITHDRAW_DELIVERED");
    return market.withdrawDelivered(order, context, cause);
  }

  private MarketCapacityPort.Order dispositionOrder(Caller caller, UUID cohort, String reference, String hold, String action) {
    var current = channel.order(caller.organization(), caller.service(), MarketChannelCommands.reference(reference))
        .filter(view -> cohort == null || cohort.equals(view.cohort()))
        .orElseThrow(() -> new MarketChannelException(Code.ORDER_NOT_FOUND));
    var scope = managed(caller, current.cohort());
    return new MarketCapacityPort.Order(scope, caller.identity(), key(action, reference), current.pool(),
        reference, current.student(), DIRECT_PURCHASE, current.amountUsd(), MarketEvidence.hold(hold));
  }

  /** Operation 5: delivers once, only after a verified COMMITTED debit.
   * @param caller approved technical caller
   * @param settlement order, optional reservation and declared hold
   * @return delivered order with the B7 debt and protection result */
  public OrderView credit(Caller caller, Settlement settlement) {
    if (settlement.hold() == null) {
      throw new MarketChannelException(Code.INVALID_REQUEST);
    }
    return settle(caller, settlement, "DELIVER", market::deliver,
        view -> isReserved(view) ? Code.DELIVERY_BLOCKED : Code.ORDER_STATE_CONFLICT);
  }

  /** Operation 6: releases once, after a verified terminal non-debit.
   * @param caller approved technical caller
   * @param settlement order, optional reservation and hold, if known
   * @return cancelled order, or the unchanged terminal order */
  public OrderView cancel(Caller caller, Settlement settlement) {
    var current = bound(caller, settlement);
    if (DELIVERED.equals(current.state())) {
      throw new MarketChannelException(Code.ALREADY_DELIVERED);
    }
    if (!isReserved(current)) {
      return current;
    }
    return settle(caller, settlement, "CANCEL", market::cancel,
        view -> DELIVERED.equals(view.state()) ? Code.ALREADY_DELIVERED : Code.ORDER_STATE_CONFLICT);
  }

  /** Operation 7: stops sales; releases only what durable state allows.
   * @param caller approved technical caller
   * @param cohort pool cohort
   * @param pool capacity pool
   * @return CLOSING (requested) or CLOSED (effective) and commitments */
  public PoolView close(Caller caller, UUID cohort, UUID pool) {
    Scope scope = managed(caller, cohort);
    MarketChannelPort.Closure closure;
    try {
      closure = channel.requestClosure(new MarketChannelPort.CloseRequest(scope, caller.identity(), pool));
    } catch (IllegalStateException unknown) {
      throw new MarketChannelException(Code.CAPACITY_POOL_NOT_FOUND, unknown);
    }
    return view(scope, pool, 0, closure);
  }

  private OrderView settle(Caller caller, Settlement settlement, String action,
      Function<MarketCapacityPort.Order, UUID> command, Function<OrderView, Code> refusal) {
    var current = bound(caller, settlement);
    var order = new MarketCapacityPort.Order(caller.scope(current.cohort()), caller.identity(),
        key(action, settlement.order()), current.pool(), settlement.order(), current.student(), DIRECT_PURCHASE,
        current.amountUsd(), MarketEvidence.hold(settlement.hold()));
    try {
      command.apply(order);
    } catch (IdempotencyConflictException conflict) {
      throw new MarketChannelException(Code.IDEMPOTENCY_CONFLICT, conflict);
    } catch (IllegalStateException rejected) {
      throw new MarketChannelException(refusal.apply(find(caller, current.cohort(), settlement.order())), rejected);
    }
    return find(caller, current.cohort(), settlement.order());
  }

  private OrderView bound(Caller caller, Settlement settlement) {
    managed(caller, settlement.cohort());
    var current = find(caller, settlement.cohort(), MarketChannelCommands.reference(settlement.order()));
    if (settlement.reservation() != null && !settlement.reservation().equals(current.reservation())) {
      throw new MarketChannelException(Code.IDEMPOTENCY_CONFLICT);
    }
    return current;
  }

  private Scope managed(Caller caller, UUID cohort) {
    if (cohort == null) {
      throw new MarketChannelException(Code.INVALID_REQUEST);
    }
    Scope scope = caller.scope(cohort);
    if (!channel.managed(scope)) {
      throw new MarketChannelException(Code.CONTEXT_NOT_FOUND);
    }
    return scope;
  }

  private OrderView find(Caller caller, UUID cohort, String reference) {
    return channel.order(caller.organization(), caller.service(), reference)
        .filter(view -> view.cohort().equals(cohort))
        .orElseThrow(() -> new MarketChannelException(Code.ORDER_NOT_FOUND));
  }

  private PoolView view(Scope scope, UUID pool, long packageCredits, MarketChannelPort.Closure closure) {
    MarketCapacityPort.CapSnapshot snapshot;
    try {
      snapshot = market.inspect(scope, pool);
    } catch (IllegalStateException unknown) {
      throw new MarketChannelException(Code.CAPACITY_POOL_NOT_FOUND, unknown);
    }
    return new PoolView(snapshot.cap(), snapshot.state(), snapshot.version(), snapshot.amounts(), packageCredits, closure);
  }

  private static OrderView sameTerms(OrderView known, Reservation reservation, BigDecimal amount) {
    if (!known.cohort().equals(reservation.cohort()) || !known.pool().equals(reservation.pool())
        || !known.student().equals(reservation.student()) || known.amountUsd().compareTo(amount) != 0) {
      throw new MarketChannelException(Code.IDEMPOTENCY_CONFLICT);
    }
    return known;
  }

  private static boolean isReserved(OrderView view) {
    return "RESERVED".equals(view.state()) || "RECONCILIATION_REQUIRED".equals(view.state());
  }

  // Transport identity derived from the stable order: a retry can never
  // open a second B7 command for the same action.
  private static UUID key(String action, String reference) {
    return UUID.nameUUIDFromBytes(("b8:" + action + ":" + reference).getBytes(StandardCharsets.UTF_8));
  }
}
