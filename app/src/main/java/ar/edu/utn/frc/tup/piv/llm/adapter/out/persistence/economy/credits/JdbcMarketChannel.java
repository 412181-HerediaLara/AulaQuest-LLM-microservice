package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditProvenancePort.Scope;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketChannelPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.ProviderCostQuotes;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.credits.CreditLotAllocator;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** B8 view of the B7 market tables: tenant-bound reads and a monotone
 * technical closure. */
@Component
public final class JdbcMarketChannel implements MarketChannelPort {
  /** Closure command operation, distinct from the human B7 closure. */
  private static final String CLOSE_OPERATION = "market.cap.close-request";
  /** Terminal closure. */
  private static final String CLOSED = "CLOSED";
  /** Own database. */
  private final JdbcTemplate jdbc;
  /** Independent financial transaction, like every B7 market command. */
  private final TransactionTemplate transactions;

  /** @param jdbcParam own database
   * @param manager financial transaction manager */
  public JdbcMarketChannel(JdbcTemplate jdbcParam, PlatformTransactionManager manager) {
    jdbc = jdbcParam;
    transactions = new TransactionTemplate(manager);
    transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
  }

  @Override
  public boolean managed(Scope scope) {
    return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from llm.credit_economy_cohorts"
        + " where course_cohort_id=? and organization_id=? and mode='MANAGED' and transition_reference is not null)",
        Boolean.class, scope.courseCohortId(), scope.organizationId()));
  }

  @Override
  public Optional<UUID> directPool(Scope scope, String offer) {
    return jdbc.query("select id from llm.credit_market_caps where organization_id=? and course_cohort_id=?"
        + " and offer_reference=? and kind='DIRECT'", (rs, row) -> rs.getObject("id", UUID.class),
        scope.organizationId(), scope.courseCohortId(), offer).stream().findFirst();
  }

  @Override
  public Optional<String> offer(Scope scope, UUID pool) {
    return jdbc.query("select offer_reference from llm.credit_market_caps where id=? and organization_id=?"
        + " and course_cohort_id=?", (rs, row) -> rs.getString(1), pool, scope.organizationId(), scope.courseCohortId())
        .stream().findFirst();
  }

  @Override
  public Optional<Long> packageCredits(Scope scope, UUID pool) {
    return jdbc.query("select package_credits from llm.credit_market_caps where id=? and organization_id=?"
        + " and course_cohort_id=? and package_credits is not null", (rs, row) -> rs.getLong(1),
        pool, scope.organizationId(), scope.courseCohortId()).stream().findFirst();
  }

  @Override
  public Optional<OrderView> order(UUID organization, String caller, String reference) {
    // Positions aggregate only the buyer's lots of this order (indexes
    // credit_lots_fifo and credit_postings_position), never the
    // credit_lot_positions view, which aggregates the whole ledger.
    return jdbc.query("""
        select o.id,o.course_cohort_id,o.cap_id,o.student_id,o.amount_usd,o.state,o.version,
          case when o.state='DELIVERED' then o.amount_usd else 0 end delivered,
          case when d.kind='WITHDRAWN_AFTER_DELIVERY' then o.amount_usd else 0 end withdrawn,
          coalesce(sum(p.consumed_usd+p.consumption_coverage_usd),0) applied,
          coalesce(sum(p.reserved_usd+p.reservation_coverage_usd),0) reserved,
          coalesce(sum(greatest(p.allocated_usd-p.consumed_usd-p.consumption_coverage_usd
            -p.reserved_usd-p.reservation_coverage_usd,0)),0) remaining,
          coalesce(bool_or(p.allocated_usd>0 and (s.backing<>'ACTIVE' or s.approval<>'APPROVED')),false) restricted
        from llm.credit_market_orders o
        left join llm.credit_market_order_dispositions d on d.order_id=o.id
        left join lateral (
          select l.source_id,
            coalesce(sum(x.delta_usd) filter (where x.dimension='ALLOCATION'),0) allocated_usd,
            coalesce(sum(x.delta_usd) filter (where x.dimension='CONSUMPTION'),0) consumed_usd,
            coalesce(sum(x.delta_usd) filter (where x.dimension='RESERVATION'),0) reserved_usd,
            coalesce(sum(x.delta_usd) filter (where x.dimension='CONSUMPTION_COVERAGE'),0) consumption_coverage_usd,
            coalesce(sum(x.delta_usd) filter (where x.dimension='RESERVATION_COVERAGE'),0) reservation_coverage_usd
          from llm.credit_lots l
          left join llm.credit_postings x on x.lot_id=l.id
          where l.course_cohort_id=o.course_cohort_id and l.student_id=o.student_id and l.order_id=o.id
          group by l.id
        ) p on true
        left join llm.credit_funding_sources s on s.id=p.source_id
        where o.organization_id=? and o.caller_service=? and o.order_reference=?
        group by o.id,d.kind
        """, (rs, row) -> new OrderView(rs.getObject("id", UUID.class), rs.getObject("course_cohort_id", UUID.class),
            rs.getObject("cap_id", UUID.class), rs.getObject("student_id", UUID.class), rs.getBigDecimal("amount_usd"),
            rs.getString("state"), rs.getLong("version"), new Position(rs.getBigDecimal("delivered"),
                rs.getBigDecimal("applied"), rs.getBigDecimal("reserved"), rs.getBigDecimal("remaining"),
                rs.getBoolean("restricted"), rs.getBigDecimal("withdrawn"))),
        organization, caller, reference).stream().findFirst();
  }

  @Override
  public Optional<String> directOrderOwner(Scope scope, String reference) {
    var owners = jdbc.queryForList("""
        select caller_service from llm.credit_market_orders
        where organization_id=? and course_cohort_id=? and order_reference=? and acquisition='DIRECT_PURCHASE'
        limit 2
        """, String.class, scope.organizationId(), scope.courseCohortId(), reference);
    return owners.size() == 1 ? Optional.of(owners.getFirst()) : Optional.empty();
  }

  @Override
  public List<PoolListing> pools(Scope scope, int limit, int offset) {
    // One read without locks, like the M2M query: never blocks sales.
    return jdbc.query(CreditMarketLifecycle.POSITIONS + CreditMarketLifecycle.GROUPED
        + " order by (c.state='OPEN') desc,c.offer_reference,c.id limit ? offset ?",
        (rs, row) -> CreditMarketLifecycle.listing(rs), scope.courseCohortId(), scope.organizationId(), limit, offset);
  }

  @Override
  public long poolCount(Scope scope) {
    return jdbc.queryForObject("select count(*) from llm.credit_market_caps where course_cohort_id=? and organization_id=?"
        + " and exists(select 1 from llm.credit_economy_cohorts e where e.course_cohort_id=credit_market_caps.course_cohort_id"
        + " and e.organization_id=credit_market_caps.organization_id)", Long.class, scope.courseCohortId(), scope.organizationId());
  }

  @Override
  public Optional<PoolListing> pool(Scope scope, UUID pool) {
    return jdbc.query(CreditMarketLifecycle.POSITIONS + " and c.id=?" + CreditMarketLifecycle.GROUPED,
        (rs, row) -> CreditMarketLifecycle.listing(rs), scope.courseCohortId(), scope.organizationId(), pool)
        .stream().findFirst();
  }

  @Override
  public Closure requestClosure(CloseRequest request) {
    return transactions.execute(status -> {
      UUID course = request.scope().courseCohortId();
      // Same cohort lock as B7 reservations: a reservation either
      // precedes the closure or sees it.
      jdbc.queryForObject("select pg_advisory_xact_lock(hashtextextended(?::text,0))", Object.class, course);
      if (!managed(request.scope())) {
        throw new IllegalStateException("Financial transition is not enabled for this organization and cohort");
      }
      var states = jdbc.queryForList("select state from llm.credit_market_caps where id=? and course_cohort_id=?"
          + " and organization_id=? and kind='DIRECT' for update", String.class, request.pool(), course,
          request.scope().organizationId());
      if (states.isEmpty()) {
        throw new IllegalStateException("Unknown financial cap in this scope");
      }
      var positions = new CreditLotPositions(jdbc);
      // Active lots only: frozen or in-review backing stays committed to the
      // pool until G03 reactivates or replaces it.
      var lots = positions.cap(request.pool(), true);
      BigDecimal releasable = positions.available(lots);
      BigDecimal held = jdbc.queryForObject("select coalesce(sum(allocated_usd),0) from llm.credit_lot_positions"
          + " where cap_id=?", BigDecimal.class, request.pool()).subtract(releasable);
      boolean pending = Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from llm.credit_market_orders"
          + " where cap_id=? and state in ('RESERVED','RECONCILIATION_REQUIRED'))", Boolean.class, request.pool()));
      String current = states.getFirst();
      String next = CLOSED.equals(current) || held.signum() == 0 && !pending ? CLOSED : "CLOSING";
      if (releasable.signum() == 0 && next.equals(current)) {
        return new Closure(releasable, pending);
      }
      // A completed credit command is immutable: every effective request
      // records its own command, and a no-op request records none.
      var recording = new CreditRecording(jdbc, course, command(request));
      for (var fragment : CreditLotAllocator.withdraw(lots, releasable)) {
        recording.post(fragment.lotId(), "ALLOCATION", fragment.amountUsd().negate(), "MARKET_CLOSURE", request.pool(), null);
      }
      jdbc.update("update llm.credit_market_caps set state=?,version=version+1 where id=?", next, request.pool());
      return new Closure(releasable, pending);
    });
  }

  private UUID command(CloseRequest request) {
    UUID id = UUID.randomUUID();
    String fingerprint = ProviderCostQuotes.configurationFingerprint(Map.of("cap", request.pool().toString()));
    jdbc.update("insert into llm.credit_commands(id,course_cohort_id,organization_id,operation,caller_service,idempotency_key,"
        + "fingerprint,request_id,traceparent,result) values (?,?,?,?,?,?,?,?,?,jsonb_build_object('cap',?::text))",
        id, request.scope().courseCohortId(), request.scope().organizationId(), CLOSE_OPERATION, request.caller().serviceId(),
        id, fingerprint, request.caller().requestId(), request.caller().traceparent(), request.pool());
    return id;
  }
}
