package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditProvenancePort.Scope;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketCapacityPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketChannelPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.credits.CreditLotAllocator;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Financial closure only; commercial confirmation comes from an agreed port. */
final class CreditMarketLifecycle {
  /** A terminal financial closure never reopens its identity. */
  private static final String CLOSED = "CLOSED";
  // allocated = still committed (deliveries moved theirs out); available =
  // allocated minus held, active approved backing, only while OPEN; reserved
  // = held by open orders; frozen = on restricted backing; delivered = history.
  /** Pool positions of one cohort; the M2M read and both teacher reads use
   * this exact projection, so their amounts can never disagree. */
  static final String POSITIONS = """
      select c.id,c.state,c.version,c.kind,c.offer_reference,c.package_credits,coalesce(sum(p.allocated_usd),0) allocated,
        coalesce(sum(case when c.state='OPEN' and s.backing='ACTIVE' and s.approval='APPROVED'
          and (c.kind<>'AUCTION' or not exists(select 1 from llm.credit_market_orders a where a.cap_id=c.id
            and a.state in ('RESERVED','RECONCILIATION_REQUIRED','DELIVERED')))
          then greatest(p.allocated_usd-p.reserved_usd,0) else 0 end),0) available,
        coalesce(sum(p.reserved_usd),0) reserved,
        coalesce(sum(p.allocated_usd) filter(where s.backing<>'ACTIVE'),0) frozen,
        (select coalesce(sum(o.amount_usd),0) from llm.credit_market_orders o
          where o.cap_id=c.id and o.state='DELIVERED') delivered
      from llm.credit_market_caps c
      join llm.credit_economy_cohorts e on e.course_cohort_id=c.course_cohort_id and e.organization_id=c.organization_id
      left join llm.credit_lot_positions p on p.cap_id=c.id
      left join llm.credit_funding_sources s on s.id=p.source_id
      where c.course_cohort_id=? and c.organization_id=?""";
  /** Grouping that closes {@link #POSITIONS}. */
  static final String GROUPED = " group by c.id,c.state,c.version,c.kind,c.offer_reference,c.package_credits";
  /** Existing transactional database. */
  private final JdbcTemplate jdbc;
  /** Human command idempotency and audit. */
  private final CreditCommandJournal journal;

  CreditMarketLifecycle(JdbcTemplate jdbcParam, CreditCommandJournal journalParam) {
    jdbc = jdbcParam;
    journal = journalParam;
  }

  UUID close(MarketCapacityPort.Close close, boolean release) {
    var context = close.context();
    return journal.execute(context, "market.cap.close", Map.of("cap", close.cap().toString(),
        "version", Long.toString(close.expectedVersion())), command -> {
          journal.lockManaged(context, cohortVersion(context.checkpoint().scope()));
          var cap = inspect(context.checkpoint().scope(), close.cap());
          if (cap.version() != close.expectedVersion()) {
            throw new IllegalStateException("Cap version conflict");
          }
          if (release) {
            var recording = new CreditRecording(jdbc, context.checkpoint().scope().courseCohortId(), command);
            var positions = new CreditLotPositions(jdbc);
            var free = positions.cap(close.cap(), false);
            for (var fragment : CreditLotAllocator.withdraw(free, positions.available(free))) {
              recording.post(fragment.lotId(), "ALLOCATION", fragment.amountUsd().negate(), "MARKET_CLOSURE", close.cap(), null);
            }
          }
          BigDecimal held = jdbc.queryForObject("select coalesce(sum(allocated_usd),0) from llm.credit_lot_positions"
              + " where cap_id=?", BigDecimal.class, close.cap());
          boolean pending = Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from llm.credit_market_orders"
              + " where cap_id=? and state in ('RESERVED','RECONCILIATION_REQUIRED'))", Boolean.class, close.cap()));
          String next = release && held.signum() == 0 && !pending ? CLOSED : "CLOSING";
          if (CLOSED.equals(cap.state())) {
            next = CLOSED;
          }
          jdbc.update("update llm.credit_market_caps set state=?,version=version+1 where id=?", next, close.cap());
        });
  }

  private long cohortVersion(Scope scope) {
    // lockManaged obtains the same advisory lock before checking this version.
    jdbc.queryForObject("select pg_advisory_xact_lock(hashtextextended(?::text,0))", Object.class, scope.courseCohortId());
    return jdbc.queryForObject("select version from llm.credit_economy_cohorts where course_cohort_id=? and organization_id=?",
        Long.class, scope.courseCohortId(), scope.organizationId());
  }

  MarketCapacityPort.CapSnapshot inspect(Scope scope, UUID cap) {
    var rows = jdbc.query(POSITIONS + " and c.id=?" + GROUPED, (rs, row) -> listing(rs).snapshot(),
        scope.courseCohortId(), scope.organizationId(), cap);
    if (rows.isEmpty()) {
      throw new IllegalStateException("Unknown financial cap in this scope");
    }
    return rows.getFirst();
  }

  /** @param rs one row of {@link #POSITIONS}
   * @return pool identity, terms and positions
   * @throws SQLException on a read failure */
  static MarketChannelPort.PoolListing listing(ResultSet rs) throws SQLException {
    var snapshot = new MarketCapacityPort.CapSnapshot(rs.getObject("id", UUID.class), rs.getString("state"),
        rs.getLong("version"), new MarketCapacityPort.CapAmounts(rs.getBigDecimal("allocated"), rs.getBigDecimal("available"),
            rs.getBigDecimal("reserved"), rs.getBigDecimal("frozen"), rs.getBigDecimal("delivered")));
    return new MarketChannelPort.PoolListing(snapshot, rs.getString("offer_reference"), rs.getString("kind"),
        rs.getObject("package_credits", Long.class));
  }
}
