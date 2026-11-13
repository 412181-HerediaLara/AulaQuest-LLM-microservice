package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditProvenancePort.Scope;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketCapacityPort.Disposition;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketCapacityPort.Order;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelException;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelException.Code;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Durable disposition reads and writes in the market ledger transaction. */
final class CreditMarketDispositions {
  /** Shared eligibility for the withdrawal command and the student view. */
  static final String WITHDRAWABLE_LOTS = """
        select p.id,p.allocated_usd from llm.credit_lot_positions p join llm.credit_funding_sources s on s.id=p.source_id
        where p.student_id is not null and p.acquisition='DIRECT_PURCHASE'
          and exists (select 1 from llm.credit_economy_cohorts c where c.course_cohort_id=p.course_cohort_id
            and c.mode='MANAGED' and c.attribution_ready)
          and p.allocated_usd>0 and s.approval='APPROVED' and s.backing='FROZEN'
          and p.consumed_usd=0 and p.consumption_coverage_usd=0 and p.reserved_usd=0 and p.reservation_coverage_usd=0
          and not exists (
            select 1 from llm.credit_lots old join llm.credit_postings history on history.lot_id=old.id
            where old.course_cohort_id=p.course_cohort_id and old.order_id=p.order_id and history.delta_usd>0
              and history.dimension in ('CONSUMPTION','CONSUMPTION_COVERAGE')
          ) and not exists (
            select 1 from llm.credit_lot_positions obligations where obligations.order_id=p.order_id
              and obligations.course_cohort_id=p.course_cohort_id
              and (obligations.reserved_usd<>0 or obligations.reservation_coverage_usd<>0)
          )
        """;
  /** Canonical financial database. */
  private final JdbcTemplate jdbc;

  CreditMarketDispositions(JdbcTemplate jdbcParam) {
    jdbc = jdbcParam;
  }

  Optional<Disposition> find(Scope scope, String service, String reference) {
    return jdbc.query("""
        select d.* from llm.credit_market_order_dispositions d join llm.credit_market_orders o on o.id=d.order_id
        where o.organization_id=? and o.course_cohort_id=? and o.caller_service=? and o.order_reference=?
        """, (rs, row) -> new Disposition(rs.getObject("command_id", UUID.class), rs.getObject("order_id", UUID.class),
        rs.getString("kind"), rs.getTimestamp("decided_at").toInstant(), rs.getString("hold_id")),
        scope.organizationId(), scope.courseCohortId(),
        service, reference).stream().findFirst();
  }

  Disposition insert(Scope scope, UUID order, UUID command, String kind, String hold, String cause) {
    return jdbc.queryForObject("""
        insert into llm.credit_market_order_dispositions(order_id,course_cohort_id,command_id,kind,hold_id,cause)
        values (?,?,?,?,?,?) returning decided_at
        """, (rs, row) -> new Disposition(command, order, kind, rs.getTimestamp(1).toInstant(), hold),
        order, scope.courseCohortId(), command, kind, hold, cause);
  }

  static List<Fragment> withdrawable(JdbcTemplate jdbc, UUID course, UUID order) {
    return jdbc.query(WITHDRAWABLE_LOTS + " and p.course_cohort_id=? and p.order_id=?",
        (rs, row) -> new Fragment(rs.getObject("id", UUID.class), rs.getBigDecimal("allocated_usd")), course, order);
  }

  void withdraw(Order order, UUID financialOrder, UUID command) {
    UUID course = order.scope().courseCohortId();
    var fragments = withdrawable(jdbc, course, financialOrder);
    BigDecimal total = fragments.stream().map(Fragment::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
    if (total.compareTo(order.amountUsd()) != 0) {
      throw new MarketChannelException(Code.ORDER_NOT_WITHDRAWABLE);
    }
    var ledger = new CreditLedgerJournal(jdbc);
    ledger.begin();
    ledger.prepare(course);
    var recording = new CreditRecording(jdbc, course, command);
    UUID allocation = UUID.randomUUID();
    for (var fragment : fragments) {
      recording.post(fragment.lot(), "ALLOCATION", fragment.amount().negate(), "ALLOCATION", allocation, null);
    }
    int written = jdbc.update("""
        insert into llm.student_ai_allocation(id,course_cohort_id,student_id,allocated_usd,source,reason,
          idempotency_key,actor_service,request_caller,created_at)
        select ?,course_cohort_id,student_id,allocated_usd-?,'MARKET_WITHDRAWAL','Retiro de compra',
          ?,'llm-service','llm-service',clock_timestamp()
        from (select * from llm.student_ai_allocation where course_cohort_id=? and student_id=?
          order by created_at desc,id desc limit 1) last where allocated_usd>=?
        """, allocation, total, financialOrder, course, order.student(), total);
    if (written == 0) {
      throw new IllegalStateException("Purchase withdrawal does not match the canonical allocation");
    }
    ledger.flush();
  }

  record Fragment(UUID lot, BigDecimal amount) { }
}
