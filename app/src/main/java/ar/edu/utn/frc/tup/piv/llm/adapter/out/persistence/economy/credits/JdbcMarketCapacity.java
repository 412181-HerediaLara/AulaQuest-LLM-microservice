package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketCapacityPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingRequestPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketPurchaseEvidencePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelException;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelException.Code;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketEvidence;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.CreditPresentationPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.credits.CreditLotAllocator;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.IdempotencyConflictException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Financial command boundary. */
@Component
public final class JdbcMarketCapacity implements MarketCapacityPort {
  /** Optimistic version column and audit key. */
  private static final String VERSION = "version";
  /** Atomic authorization of a direct sale pool. */
  private static final String PROVISION = "market.cap.provision";
  /** Direct purchase terms and states. */
  private static final String DIRECT_PURCHASE = "DIRECT_PURCHASE";
  /** State of a historically delivered order. */
  private static final String DELIVERED = "DELIVERED";
  /** Durable held reservation state. */
  private static final String RESERVED = "RESERVED";
  /** Durable ambiguous state. */
  private static final String RECONCILIATION_REQUIRED = "RECONCILIATION_REQUIRED";
  /** Bound package column and journal key. */
  private static final String PACKAGE_CREDITS = "package_credits";
  /** Reservation posting dimension. */
  private static final String RESERVATION = "RESERVATION";
  /** Durable state column. */
  private static final String STATE = "state";
  /** Accounting dimension or reference. */
  private static final String MARKET_ORDER = "MARKET_ORDER";
  /** Accounting dimension or reference. */
  private static final String ALLOCATION = "ALLOCATION";
  /** Accounting dimension or reference. */
  private static final String AUCTION = "AUCTION";
  /** Own database. */
  private final JdbcTemplate jdbc;
  /** Financial transaction. */
  private final TransactionTemplate transactions;
  /** Human command identity. */
  private final CreditCommandJournal journal;
  /** No production adapter until the commercial agreement. */
  private final Optional<MarketPurchaseEvidencePort> evidencePort;
  /** Source positions. */
  private final CreditLotPositions positions;
  /** Transport idempotency in the financial transaction. */
  private final CreditMarketCommands commands;
  /** Shared terminal proof of a paid order. */
  private final CreditMarketDispositions dispositions;

  /** @param jdbcParam own database
   * @param manager financial transaction manager
   * @param mapper immutable command serialization
   * @param evidenceParam agreed adapter, absent by default */
  public JdbcMarketCapacity(JdbcTemplate jdbcParam, PlatformTransactionManager manager, ObjectMapper mapper,
      Optional<MarketPurchaseEvidencePort> evidenceParam) {
    jdbc = jdbcParam;
    transactions = new TransactionTemplate(manager);
    transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    journal = new CreditCommandJournal(jdbc, mapper, manager);
    evidencePort = evidenceParam;
    positions = new CreditLotPositions(jdbc);
    commands = new CreditMarketCommands(jdbc);
    dispositions = new CreditMarketDispositions(jdbc);
  }

  @Override
  public UUID configureCap(Cap cap) {
    return configureCap(cap, null);
  }

  @Override
  public UUID provisionCap(Cap cap, long packageCredits) {
    CreditPresentationPolicy.usdForWholeCredits(Long.toString(packageCredits));
    if (cap.expectedVersion() != 0 || !DIRECT_PURCHASE.equals(cap.acquisition())) {
      throw new IllegalArgumentException("Initial direct purchase commitment required");
    }
    return configureCap(cap, packageCredits);
  }

  private UUID configureCap(Cap cap, Long packageCredits) {
    if (cap.expectedVersion() > 0) {
      evidence().requireCapRelease(cap);
    }
    UUID[] result = new UUID[1];
    var terms = new java.util.HashMap<>(Map.of("offer", cap.offerReference(),
        "acquisition", cap.acquisition(), "amount", cap.amountUsd().toPlainString(),
        VERSION, Long.toString(cap.expectedVersion())));
    if (packageCredits != null) {
      terms.put(PACKAGE_CREDITS, packageCredits.toString());
    }
    UUID command = journal.execute(cap.context(), packageCredits == null ? "market.cap.set" : PROVISION, terms, id -> {
          UUID course = cap.context().checkpoint().scope().courseCohortId();
          lock(cap.context().checkpoint().scope().organizationId(), course);
          result[0] = configureLocked(cap, packageCredits, course, id);
        });
    if (result[0] != null) {
      return result[0];
    }
    return jdbc.queryForObject("select id from llm.credit_market_caps where organization_id=? and course_cohort_id=?"
        + " and offer_reference=? and exists(select 1 from llm.credit_commands where id=?)", UUID.class,
        cap.context().checkpoint().scope().organizationId(), cap.context().checkpoint().scope().courseCohortId(),
        cap.offerReference(), command);
  }

  private UUID configureLocked(Cap cap, Long packageCredits, UUID course, UUID command) {
    String packageColumn = packageCredits == null ? "null::bigint" : PACKAGE_CREDITS;
    var current = jdbc.query("select id,version,kind,state," + packageColumn + " as package_credits from llm.credit_market_caps"
        + " where organization_id=? and course_cohort_id=? and offer_reference=?",
        (rs, row) -> new CapState(rs.getObject("id", UUID.class), rs.getLong(VERSION), rs.getString("kind"), rs.getString(STATE),
            rs.getObject(PACKAGE_CREDITS, Long.class)),
        cap.context().checkpoint().scope().organizationId(), course, cap.offerReference());
    String kind = AUCTION.equals(cap.acquisition()) ? AUCTION : "DIRECT";
    UUID pool;
    if (current.isEmpty()) {
      pool = createCap(cap, course, kind);
    } else {
      var previous = current.getFirst();
      if (packageCredits != null) {
        return resumeLegacyProvision(cap, packageCredits, previous);
      }
      if (previous.version() != cap.expectedVersion() || !kind.equals(previous.kind()) || !"OPEN".equals(previous.state())) {
        throw new IllegalStateException("Cap version conflict");
      }
      pool = previous.id();
      jdbc.update("update llm.credit_market_caps set version=version+1 where id=?", pool);
    }
    changeCap(cap, command, pool);
    if (packageCredits != null) {
      bind(pool, packageCredits);
    }
    return pool;
  }

  private UUID createCap(Cap cap, UUID course, String kind) {
    if (cap.expectedVersion() != 0) {
      throw new IllegalStateException("Cap version conflict");
    }
    UUID pool = UUID.randomUUID();
    jdbc.update("insert into llm.credit_market_caps(id,course_cohort_id,organization_id,authorized_by,offer_reference,kind,state)"
        + " values (?,?,?,?,?,?,'OPEN')", pool, course, cap.context().checkpoint().scope().organizationId(),
        cap.context().actor(), cap.offerReference(), kind);
    return pool;
  }

  private void bind(UUID pool, long packageCredits) {
    jdbc.update("update llm.credit_market_caps set package_credits=?,version=version+1 where id=?", packageCredits, pool);
  }

  private UUID resumeLegacyProvision(Cap cap, long packageCredits, CapState previous) {
    var context = cap.context();
    var scope = context.checkpoint().scope();
    boolean original = Boolean.TRUE.equals(jdbc.queryForObject("""
        select exists(select 1 from llm.credit_commands where organization_id=? and course_cohort_id=?
          and caller_service='llm-service' and actor_user_id=? and idempotency_key=? and operation='market.cap.set'
          and result->'payload'->>'offer'=? and result->'payload'->>'acquisition'='DIRECT_PURCHASE'
          and result->'payload'->>'version'='0' and (result->'payload'->>'amount')::numeric=?
          and result->>'evidence'=?)
        """, Boolean.class, scope.organizationId(), scope.courseCohortId(), context.actor(), context.key(),
        cap.offerReference(), cap.amountUsd(), context.checkpoint().evidenceReference()));
    if (!original || !"DIRECT".equals(previous.kind()) || previous.packageCredits() != null
        && previous.packageCredits() != packageCredits) {
      throw new IdempotencyConflictException("The offer already has another authorization", null);
    }
    if (previous.packageCredits() == null) {
      if (!"OPEN".equals(previous.state()) || previous.version() != 1) {
        throw new IllegalStateException("Legacy pool requires reconciliation");
      }
      bind(previous.id(), packageCredits);
    }
    return previous.id();
  }

  private void changeCap(Cap cap, UUID command, UUID capId) {
    UUID course = cap.context().checkpoint().scope().courseCohortId();
    BigDecimal before = jdbc.queryForObject("select coalesce(sum(allocated_usd),0) from llm.credit_lot_positions"
        + " where cap_id=?", BigDecimal.class, capId);
    BigDecimal delta = cap.amountUsd().subtract(before);
    if (delta.signum() > 0) {
      if (positions.courseAvailable(course).compareTo(delta) < 0) {
        throw new IllegalStateException("Insufficient usable course capacity");
      }
      for (var fragment : CreditLotAllocator.reserve(positions.course(course), delta)) {
        UUID lot = UUID.randomUUID();
        jdbc.update("insert into llm.credit_lots(id,course_cohort_id,source_id,parent_id,cap_id,acquisition,fifo_at)"
            + " select ?,course_cohort_id,source_id,id,?,'FREE',fifo_at from llm.credit_lots where id=?", lot, capId, fragment.lotId());
        journal.post(command, course, lot, ALLOCATION, fragment.amountUsd(), capId);
      }
    } else if (delta.signum() < 0) {
      for (var fragment : CreditLotAllocator.withdraw(capLots(capId, false), delta.negate())) {
        journal.post(command, course, fragment.lotId(), ALLOCATION, fragment.amountUsd().negate(), capId);
      }
    }
  }

  @Override
  public UUID bindPackage(PackageBinding binding) {
    return journal.execute(binding.context(), "market.cap.package", Map.of("cap", binding.cap().toString(),
        "offer", binding.offerReference(), PACKAGE_CREDITS, Long.toString(binding.packageCredits()),
        VERSION, Long.toString(binding.expectedVersion())), command -> {
          var scope = binding.context().checkpoint().scope();
          lock(scope.organizationId(), scope.courseCohortId());
          var rows = jdbc.queryForList("select package_credits,version,state from llm.credit_market_caps"
              + " where id=? and organization_id=? and course_cohort_id=? and offer_reference=? and kind='DIRECT' for update",
              binding.cap(), scope.organizationId(), scope.courseCohortId(), binding.offerReference());
          if (rows.isEmpty()) {
            throw new MarketChannelException(Code.CAPACITY_POOL_NOT_FOUND);
          }
          var previous = rows.getFirst();
          if (previous.get(PACKAGE_CREDITS) != null) {
            if (((Number) previous.get(PACKAGE_CREDITS)).longValue() != binding.packageCredits()) {
              throw new IdempotencyConflictException("Package definition cannot change", null);
            }
          } else {
            if (!"OPEN".equals(previous.get(STATE))
                || ((Number) previous.get(VERSION)).longValue() != binding.expectedVersion()) {
              throw new MarketChannelException(Code.CAPACITY_POOL_CLOSED);
            }
            jdbc.update("update llm.credit_market_caps set package_credits=?,version=version+1 where id=?",
                binding.packageCredits(), binding.cap());
          }
        });
  }

  @Override
  public Replenished replenishCap(Replenishment replenishment) {
    return new CreditMarketReplenishment(jdbc, journal).replenish(replenishment);
  }

  @Override
  public UUID reserve(Order order) {
    return act(order, "RESERVE", id -> {
      var lots = capLots(order.cap(), true);
      boolean enough = positions.available(lots).compareTo(order.amountUsd()) >= 0 && availableAward(order);
      jdbc.update("update llm.credit_market_orders set state=?,version=version+1 where id=?",
          enough ? RESERVED : "REJECTED", id);
      if (enough) {
        var recording = recording(order);
        for (var fragment : CreditLotAllocator.reserve(lots, order.amountUsd())) {
          recording.post(fragment.lotId(), RESERVATION, fragment.amountUsd(), MARKET_ORDER, id, null);
        }
      }
    });
  }

  @Override
  public UUID deliver(Order order) {
    return act(order, "DELIVER", id -> {
      var recording = recording(order);
      var held = held(id);
      if (held.stream().map(CreditLotAllocator.Fragment::amountUsd).reduce(BigDecimal.ZERO, BigDecimal::add)
          .compareTo(order.amountUsd()) != 0 || held.stream().anyMatch(value -> !positions.active(value.lotId()))) {
        throw new IllegalStateException("Order backing is restricted; commercial reconciliation is required");
      }
      var ledger = new CreditLedgerJournal(jdbc);
      ledger.begin();
      ledger.prepare(order.scope().courseCohortId());
      UUID allocation = UUID.randomUUID();
      var acquisitions = new CreditAllocationJournal(jdbc);
      for (var fragment : held) {
        recording.post(fragment.lotId(), RESERVATION, fragment.amountUsd().negate(), MARKET_ORDER, id, null);
        recording.post(fragment.lotId(), ALLOCATION, fragment.amountUsd().negate(), MARKET_ORDER, id, null);
        UUID lot = UUID.randomUUID();
        jdbc.update("insert into llm.credit_lots(id,course_cohort_id,source_id,parent_id,student_id,order_id,acquisition,fifo_at)"
            + " select ?,course_cohort_id,source_id,id,?,?,?,fifo_at from llm.credit_lots where id=?",
            lot, order.student(), id, order.acquisition(), fragment.lotId());
        recording.post(lot, ALLOCATION, fragment.amountUsd(), ALLOCATION, allocation, null);
        acquisitions.cover(recording, order.scope().courseCohortId(), order.student(), lot, fragment.amountUsd());
      }
      jdbc.update("insert into llm.student_ai_allocation(id,course_cohort_id,student_id,allocated_usd,source,reason,"
          + "idempotency_key,actor_service,request_caller,credit_delta_usd,created_at)"
          + " select ?,?,?,coalesce((select allocated_usd from llm.student_ai_allocation where course_cohort_id=?"
          + " and student_id=? order by created_at desc,id desc limit 1),0)+?,'MARKET_PURCHASE',"
          + "'Compra respaldada',?,?,?,?,clock_timestamp()",
          allocation, order.scope().courseCohortId(), order.student(), order.scope().courseCohortId(), order.student(),
          order.amountUsd(), id, order.actor().serviceId(), order.actor().serviceId(), order.amountUsd());
      jdbc.update("update llm.credit_market_orders set state='DELIVERED',version=version+1,result=jsonb_build_object('allocation',?::text)"
          + " where id=?", allocation, id);
      ledger.flush();
    });
  }

  @Override
  public UUID cancel(Order order) {
    return act(order, "CANCEL", id -> {
      var recording = recording(order);
      for (var fragment : held(id)) {
        recording.post(fragment.lotId(), RESERVATION, fragment.amountUsd().negate(), MARKET_ORDER, id, null);
      }
      jdbc.update("update llm.credit_market_orders set state='CANCELLED',version=version+1 where id=?", id);
    });
  }

  @Override
  public Optional<Disposition> disposition(Order order) {
    return dispositions.find(order.scope(), order.actor().serviceId(), order.reference());
  }

  @Override
  public Disposition closeUndelivered(Order order, String cause) {
    if (!DIRECT_PURCHASE.equals(order.acquisition())) {
      throw new MarketChannelException(Code.ORDER_STATE_CONFLICT);
    }
    String hold = MarketEvidence.declaredHold(order.evidence()).orElseThrow(() -> new MarketChannelException(Code.INVALID_REQUEST));
    if (disposition(order).isEmpty()) {
      if (DELIVERED.equals(inspect(order).state())) {
        throw new MarketChannelException(Code.ORDER_ALREADY_DELIVERED);
      }
      evidence().requireEvidence(order, "CLOSE_UNDELIVERED");
    }
    return transactions.execute(status -> closePaid(order, cause, hold));
  }

  private Disposition closePaid(Order order, String cause, String hold) {
    String action = "CLOSE_UNDELIVERED";
    commands.lock(order, action);
    lockOrder(order);
    lock(order.scope().organizationId(), order.scope().courseCohortId());
    var snapshot = inspect(order);
    if (DELIVERED.equals(snapshot.state())) {
      throw new MarketChannelException(Code.ORDER_ALREADY_DELIVERED);
    }
    boolean replay = commands.register(order, action, snapshot.order(), cause);
    if (replay) {
      return disposition(order).orElseThrow();
    }
    if (!RESERVED.equals(snapshot.state()) && !RECONCILIATION_REQUIRED.equals(snapshot.state())) {
      throw new MarketChannelException(Code.ORDER_STATE_CONFLICT);
    }
    var recording = recording(order);
    for (var fragment : held(snapshot.order())) {
      recording.post(fragment.lotId(), RESERVATION, fragment.amountUsd().negate(), MARKET_ORDER, snapshot.order(), null);
    }
    jdbc.update("update llm.credit_market_orders set state='CLOSED_UNDELIVERED',version=version+1 where id=?", snapshot.order());
    return dispositions.insert(order.scope(), snapshot.order(), commandId(), "CLOSED_UNDELIVERED", hold, cause);
  }

  @Override
  public Disposition withdrawDelivered(Order order, FundingRequestPort.Context context, String cause) {
    if (!context.checkpoint().scope().equals(order.scope())) {
      throw new MarketChannelException(Code.CONTEXT_MISMATCH);
    }
    String hold = MarketEvidence.declaredHold(order.evidence()).orElseThrow(() -> new MarketChannelException(Code.INVALID_REQUEST));
    if (disposition(order).isEmpty()) {
      evidence().requireEvidence(order, "WITHDRAW_DELIVERED");
    }
    UUID proof = journal.execute(context, "market.order.withdraw", Map.of("order", order.reference(),
        "caller", order.actor().serviceId(), "hold", hold, "cause", cause, "student", order.student().toString()),
        command -> withdrawPaid(order, cause, hold, command));
    return disposition(order).filter(value -> proof.equals(value.proof()))
        .orElseThrow(() -> new MarketChannelException(Code.IDEMPOTENCY_CONFLICT));
  }

  private void withdrawPaid(Order order, String cause, String hold, UUID command) {
    lockOrder(order);
    lock(order.scope().organizationId(), order.scope().courseCohortId());
    var snapshot = inspect(order);
    if (disposition(order).isPresent()) {
      throw new MarketChannelException(Code.ORDER_CLOSED);
    }
    if (!DELIVERED.equals(snapshot.state()) || !DIRECT_PURCHASE.equals(order.acquisition())) {
      throw new MarketChannelException(Code.ORDER_NOT_WITHDRAWABLE);
    }
    if (!commands.deliveredWith(order, snapshot.order())) {
      throw new MarketChannelException(Code.PAYMENT_EVIDENCE_MISMATCH);
    }
    dispositions.withdraw(order, snapshot.order(), command);
    dispositions.insert(order.scope(), snapshot.order(), command, "WITHDRAWN_AFTER_DELIVERY", hold, cause);
    jdbc.update("update llm.credit_market_orders set version=version+1 where id=?", snapshot.order());
  }

  @Override
  public UUID close(Close close) {
    boolean release = evidencePort.map(port -> port.canReleaseClosedOffer(close)).orElse(false);
    return new CreditMarketLifecycle(jdbc, journal).close(close, release);
  }

  @Override
  public UUID uncertain(Order order) {
    return act(order, "UNCERTAIN", id -> jdbc.update("update llm.credit_market_orders"
        + " set state='RECONCILIATION_REQUIRED',version=version+1 where id=?", id));
  }

  @Override
  public CapSnapshot inspect(ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditProvenancePort.Scope scope, UUID cap) {
    return new CreditMarketLifecycle(jdbc, journal).inspect(scope, cap);
  }

  @Override
  public OrderSnapshot inspect(Order order) {
    var rows = jdbc.queryForList("select * from llm.credit_market_orders"
        + " where organization_id=? and caller_service=? and order_reference=?",
        order.scope().organizationId(), order.actor().serviceId(), order.reference());
    if (rows.isEmpty()) {
      throw new IllegalStateException("Unknown financial order");
    }
    var row = rows.getFirst();
    requireTerms(order, row);
    return new OrderSnapshot((UUID) row.get("id"), (String) row.get(STATE), ((Number) row.get(VERSION)).longValue());
  }

  private boolean availableAward(Order order) {
    return !AUCTION.equals(order.acquisition()) || !Boolean.TRUE.equals(jdbc.queryForObject(
        "select exists(select 1 from llm.credit_market_orders where cap_id=?"
            + " and state in ('RESERVED','RECONCILIATION_REQUIRED','DELIVERED')"
            + " and not (caller_service=? and order_reference=?))", Boolean.class,
        order.cap(), order.actor().serviceId(), order.reference()));
  }

  private UUID act(Order order, String action, Consumer<UUID> operation) {
    requireUndisposedDelivery(order, action);
    evidence().requireEvidence(order, action);
    return transactions.execute(status -> {
      commands.lock(order, action);
      lockOrder(order);
      lock(order.scope().organizationId(), order.scope().courseCohortId());
      requireUndisposedDelivery(order, action);
      var rows = jdbc.queryForList("select * from llm.credit_market_orders"
          + " where organization_id=? and caller_service=? and order_reference=?",
          order.scope().organizationId(), order.actor().serviceId(), order.reference());
      if (rows.isEmpty()) {
        if (!"RESERVE".equals(action)) {
          throw new IllegalStateException("Order must be reserved before delivery or cancellation");
        }
        requireCap(order);
        UUID id = UUID.randomUUID();
        jdbc.update("insert into llm.credit_market_orders(id,course_cohort_id,organization_id,cap_id,caller_service,"
            + "order_reference,student_id,amount_usd,acquisition,state,evidence_reference) values (?,?,?,?,?,?,?,?,?,'RESERVED',?)",
            id, order.scope().courseCohortId(), order.scope().organizationId(), order.cap(), order.actor().serviceId(),
            order.reference(), order.student(), order.amountUsd(), order.acquisition(), order.evidence());
        commands.register(order, action, id);
        operation.accept(id);
        return id;
      }
      var row = rows.getFirst();
      UUID id = (UUID) row.get("id");
      requireTerms(order, row);
      String state = (String) row.get(STATE);
      boolean replay = commands.register(order, action, id);
      if (replay || "RESERVE".equals(action) || "DELIVER".equals(action) && DELIVERED.equals(state)
          || "CANCEL".equals(action) && "CANCELLED".equals(state)
          || "UNCERTAIN".equals(action) && RECONCILIATION_REQUIRED.equals(state)) {
        return id;
      }
      if (!RESERVED.equals(state) && !RECONCILIATION_REQUIRED.equals(state)) {
        throw new IllegalStateException("Terminal financial order cannot be resurrected");
      }
      operation.accept(id);
      return id;
    });
  }

  private void requireUndisposedDelivery(Order order, String action) {
    if ("DELIVER".equals(action) && disposition(order).isPresent()) {
      throw new MarketChannelException(Code.ORDER_CLOSED);
    }
  }

  private void lockOrder(Order order) {
    jdbc.queryForObject("select pg_advisory_xact_lock(hashtextextended(?,0))", Object.class,
        "market-order:" + order.scope().organizationId() + ":" + order.actor().serviceId() + ":" + order.reference());
  }

  private static void requireTerms(Order order, Map<String, Object> row) {
    if (!order.scope().courseCohortId().equals(row.get("course_cohort_id")) || !order.cap().equals(row.get("cap_id"))
        || !order.student().equals(row.get("student_id")) || !order.acquisition().equals(row.get("acquisition"))
        || order.amountUsd().compareTo((BigDecimal) row.get("amount_usd")) != 0) {
      throw new IdempotencyConflictException("Commercial identity cannot change financial terms", null);
    }
  }

  private void lock(UUID organization, UUID course) {
    jdbc.queryForObject("select pg_advisory_xact_lock(hashtextextended(?::text,0))", Object.class, course);
    if (!Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from llm.credit_economy_cohorts"
        + " where course_cohort_id=? and organization_id=? and mode='MANAGED' and transition_reference is not null)",
        Boolean.class, course, organization))) {
      throw new IllegalStateException("Financial transition is not enabled for this organization and cohort");
    }
  }

  private void requireCap(Order order) {
    if (!Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from llm.credit_market_caps where id=?"
        + " and course_cohort_id=? and organization_id=? and state='OPEN' and kind=?)", Boolean.class, order.cap(),
        order.scope().courseCohortId(), order.scope().organizationId(), AUCTION.equals(order.acquisition()) ? AUCTION : "DIRECT"))) {
      throw new IllegalStateException("Unavailable financial cap");
    }
    if (!AUCTION.equals(order.acquisition())) {
      // Called only for a NEW order, under the same cohort lock as binding
      // and closure. Legacy replays/delivery keep their original quantity.
      Long size = jdbc.queryForObject("select package_credits from llm.credit_market_caps where id=?", Long.class, order.cap());
      if (size == null) {
        throw new MarketChannelException(Code.PACKAGE_NOT_CONFIGURED);
      }
      if (order.amountUsd().compareTo(new BigDecimal(CreditPresentationPolicy.usdForWholeCredits(size.toString()))) != 0) {
        throw new MarketChannelException(Code.PACKAGE_MISMATCH);
      }
    }
  }

  private List<CreditLotAllocator.Lot> capLots(UUID cap, boolean activeOnly) {
    return positions.cap(cap, activeOnly);
  }

  private List<CreditLotAllocator.Fragment> held(UUID order) {
    return jdbc.query("select lot_id,sum(delta_usd) amount from llm.credit_postings"
        + " where reference_type='MARKET_ORDER' and reference_id=? and dimension='RESERVATION'"
        + " group by lot_id having sum(delta_usd)>0 order by min(sequence)",
        (rs, row) -> new CreditLotAllocator.Fragment(rs.getObject("lot_id", UUID.class), rs.getBigDecimal("amount")), order);
  }

  private CreditRecording recording(Order order) {
    return new CreditRecording(jdbc, order.scope().courseCohortId(), commandId());
  }

  private UUID commandId() {
    return UUID.fromString(jdbc.queryForObject("select current_setting('llm.credit_market_command')", String.class));
  }

  private MarketPurchaseEvidencePort evidence() {
    return evidencePort.orElseThrow(() -> new IllegalStateException("Commercial adapter is pending team agreement"));
  }

  /** @param id cap identity
   * @param version optimistic version
   * @param kind financial reward kind
   * @param state financial closure state
   * @param packageCredits immutable package size, if bound */
  private record CapState(UUID id, long version, String kind, String state, Long packageCredits) { }
}
