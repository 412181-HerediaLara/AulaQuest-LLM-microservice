package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditEconomyQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditProvenancePort.Scope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.CreditPresentationPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.credits.ProtectedAllocation;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Read-only repeatable snapshots; GET never enrolls or initializes accounts. */
@Component
public final class JdbcCreditEconomyQueries implements CreditEconomyQueryPort {
  /** AI domain of the ledger fact a posting references, in the same cohort.
   * Canonical postings name the fact (FIXED, REQUEST, ATTEMPT); TRACKING ones
   * name the ledger table. Primary-key lookups, so a posting never multiplies;
   * openings, checkpoints and non-AI references stay null. */
  private static final String POSTING_DOMAIN = """
      case
        when p.reference_type in ('FIXED','gateway_economic_operations') then (select o.domain
          from llm.gateway_economic_operations o join llm.gateway_economic_accounts a on a.id=o.account_id
          where o.id=p.reference_id and a.course_cohort_id=p.course_cohort_id)
        when p.reference_type in ('REQUEST','gateway_economic_requests') then (select r.domain
          from llm.gateway_economic_requests r join llm.gateway_economic_accounts a on a.id=r.account_id
          where r.id=p.reference_id and a.course_cohort_id=p.course_cohort_id)
        when p.reference_type in ('ATTEMPT','gateway_economic_attempt_balances') then (select g.domain
          from llm.gateway_economic_attempt_balances b join llm.gateway_economic_requests r on r.id=b.request_id
          join llm.gateway_economic_accounts a on a.id=r.account_id join llm.ai_call_log g on g.id=b.attempt_id
          where b.attempt_id=p.reference_id and a.course_cohort_id=p.course_cohort_id)
        when p.reference_type='gateway_economic_entries' then (select g.domain
          from llm.gateway_economic_entries e join llm.gateway_economic_accounts a on a.id=e.account_id
          join llm.ai_call_log g on g.id=e.attempt_id
          where e.id=p.reference_id and a.course_cohort_id=p.course_cohort_id)
      end domain""";
  /** Own database. */
  private final JdbcTemplate jdbc;
  /** SQL projection kind column. */
  private static final String KIND = "kind";
  /** Consistent snapshot across projections. */
  private final TransactionTemplate reads;

  /** @param jdbcParam own database
   * @param manager transaction manager */
  public JdbcCreditEconomyQueries(JdbcTemplate jdbcParam, PlatformTransactionManager manager) {
    jdbc = jdbcParam;
    reads = new TransactionTemplate(manager);
    reads.setReadOnly(true);
    reads.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    reads.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
  }

  @Override
  public Course course(Scope scope) {
    return snapshot(scope, () -> {
      var checkpoint = jdbc.queryForMap("select mode,version from llm.credit_economy_cohorts where course_cohort_id=?",
          scope.courseCohortId());
      var sources = jdbc.queryForMap("select coalesce(sum(funding_usd),0) total,"
          + "coalesce(sum(funding_usd) filter(where kind in ('ADMIN','LEGACY_UNKNOWN')),0) institutional,"
          + "coalesce(sum(funding_usd) filter(where kind='TEACHER'),0) teacher,"
          + "coalesce(sum(greatest(funding_usd-course_consumed_usd-"
          + "coalesce((select sum(consumed_usd+consumption_coverage_usd) from llm.credit_lot_positions l"
          + " where l.source_id=s.source_id and l.student_id is not null),0),0))"
          + " filter(where backing<>'ACTIVE' and approval='APPROVED'),0) frozen"
          + " from llm.credit_source_positions s where course_cohort_id=?", scope.courseCohortId());
      var lots = jdbc.queryForMap("select coalesce(sum(allocated_usd) filter(where student_id is not null),0) assigned,"
          + "coalesce(sum(allocated_usd) filter(where cap_id is not null),0) market"
          + " from llm.credit_lot_positions where course_cohort_id=?", scope.courseCohortId());
      return new Course(scope.courseCohortId(), (String) checkpoint.get("mode"), ((Number) checkpoint.get("version")).longValue(),
          CreditPresentationPolicy.VERSION, new CourseFinances(credits(value(sources, "total")), credits(value(sources, "institutional")),
              credits(value(sources, "teacher")), credits(value(lots, "assigned")), credits(value(lots, "market")),
              credits(value(sources, "frozen")), credits(new CreditLotPositions(jdbc).courseAvailable(scope.courseCohortId()))));
    });
  }

  @Override
  public Student student(Scope scope, UUID student) {
    return snapshot(scope, () -> studentPosition(scope, student));
  }

  private Student studentPosition(Scope scope, UUID student) {
    var totals = jdbc.queryForMap("""
        with p as (select l.*,s.backing,s.restriction_reason,
          consumed_usd+consumption_coverage_usd c,reserved_usd+reservation_coverage_usd r,
          greatest(allocated_usd-consumed_usd-consumption_coverage_usd,0) pending,
          greatest(allocated_usd-consumed_usd-consumption_coverage_usd-reserved_usd-reservation_coverage_usd,0) free,
          acquisition in ('DIRECT_PURCHASE','AUCTION') purchased
          from llm.credit_lot_positions l join llm.credit_funding_sources s on s.id=l.source_id
          where l.course_cohort_id=? and l.student_id=?)
        select coalesce(sum(allocated_usd),0) assigned,coalesce(sum(consumed_usd),0) consumed,
          coalesce(sum(reserved_usd),0) reserved,
          greatest(coalesce(sum(case when backing='ACTIVE' then free else 0 end-greatest(c+r-allocated_usd,0)),0),0) usable,
          coalesce(sum(free) filter(where purchased),0) purchased_free,
          coalesce(sum(pending-free) filter(where purchased),0) purchased_reserved,
          coalesce(sum(pending) filter(where backing<>'ACTIVE'),0) frozen,
          coalesce(sum(free) filter(where backing<>'ACTIVE'),0) frozen_unreserved,
          coalesce(sum(pending) filter(where backing<>'ACTIVE' and purchased),0) purchased_frozen,
          coalesce(sum(free) filter(where not purchased),0) reducible,
          min(restriction_reason) filter(where backing<>'ACTIVE' and pending>0) reason from p
        """, scope.courseCohortId(), student);
    BigDecimal assigned = value(totals, "assigned");
    BigDecimal consumed = value(totals, "consumed");
    BigDecimal reserved = value(totals, "reserved");
    BigDecimal purchasedFree = value(totals, "purchased_free");
    BigDecimal minimum = ProtectedAllocation.minimum(consumed, reserved, purchasedFree);
    BigDecimal gross = jdbc.queryForObject("select coalesce(sum(credit_delta_usd),0) from llm.student_ai_allocation"
        + " where course_cohort_id=? and student_id=? and source='MARKET_PURCHASE'", BigDecimal.class, scope.courseCohortId(), student);
    BigDecimal covered = jdbc.queryForObject("select coalesce(sum(p.delta_usd+coalesce((select sum(c.delta_usd)"
        + " from llm.credit_postings c where c.related_posting_id=p.id and c.dimension='CONSUMPTION_COVERAGE'"
        + " and c.delta_usd<0),0)),0) from llm.credit_postings p join llm.credit_commands cmd on cmd.id=p.command_id"
        + " join llm.credit_lots l on l.id=p.lot_id where p.course_cohort_id=? and l.student_id=?"
        + " and p.dimension='CONSUMPTION_COVERAGE' and p.delta_usd>0 and cmd.operation='market.order.deliver'",
        BigDecimal.class, scope.courseCohortId(), student);
    // Same snapshot as the balances: both describe one instant.
    String mode = jdbc.queryForObject("select mode from llm.credit_economy_cohorts where course_cohort_id=? and organization_id=?",
        String.class, scope.courseCohortId(), scope.organizationId());
    return new Student(scope.courseCohortId(), student, mode, CreditPresentationPolicy.VERSION,
        new Balance(credits(assigned), credits(consumed), credits(reserved), credits(assigned.subtract(consumed).subtract(reserved)),
            credits(value(totals, "usable"))),
        new Acquired(credits(gross), credits(covered), credits(value(totals, "purchased_reserved")), credits(purchasedFree),
            credits(purchasedFree.add(value(totals, "purchased_reserved")))),
        new Restrictions(credits(value(totals, "frozen")), credits(value(totals, "purchased_frozen")),
            (String) totals.get("reason"), credits(value(totals, "frozen_unreserved"))),
        new Reduction(credits(minimum), credits(ProtectedAllocation.maximumReduction(assigned, minimum, value(totals, "reducible")))),
        breakdown(scope, student), purchases(scope, student));
  }

  private List<SourceBalance> breakdown(Scope scope, UUID student) {
    return jdbc.query("""
        with p as (
          select l.*,s.kind,s.backing,s.approval,s.restriction_reason,s.restricted_at,
            consumed_usd+consumption_coverage_usd c,reserved_usd+reservation_coverage_usd r,
            greatest(allocated_usd-consumed_usd-consumption_coverage_usd-reserved_usd-reservation_coverage_usd,0) free
          from llm.credit_lot_positions l join llm.credit_funding_sources s on s.id=l.source_id
          where l.course_cohort_id=? and l.student_id=? and s.organization_id=?
        )
        select kind,acquisition,backing,restriction_reason,restricted_at,sum(allocated_usd) assigned,
          sum(c) consumed,sum(r) reserved,
          coalesce(sum(free) filter(where backing='ACTIVE' and approval='APPROVED'),0) usable,
          coalesce(sum(free) filter(where backing<>'ACTIVE'),0) frozen
        from p group by kind,acquisition,backing,restriction_reason,restricted_at
        order by kind,acquisition,backing,restricted_at
        """, (rs, row) -> {
          var since = rs.getTimestamp("restricted_at");
          return new SourceBalance(rs.getString(KIND), rs.getString("acquisition"), rs.getString("backing"),
              rs.getString("restriction_reason"), since == null ? null : since.toInstant(), credits(rs.getBigDecimal("assigned")),
              credits(rs.getBigDecimal("consumed")), credits(rs.getBigDecimal("reserved")), credits(rs.getBigDecimal("usable")),
              credits(rs.getBigDecimal("frozen")));
        }, scope.courseCohortId(), student, scope.organizationId());
  }

  private List<Purchase> purchases(Scope scope, UUID student) {
    return jdbc.query("""
        select o.id,o.order_reference,o.amount_usd,d.kind,coalesce(sum(greatest(
          p.allocated_usd-p.consumed_usd-p.consumption_coverage_usd-p.reserved_usd-p.reservation_coverage_usd,0)),0) remaining,
          d.kind is null and o.amount_usd=eligible.amount eligible
        from llm.credit_market_orders o
        left join llm.credit_market_order_dispositions d on d.order_id=o.id
        left join llm.credit_lot_positions p on p.order_id=o.id and p.student_id=o.student_id
        left join lateral (
          select sum(lots.allocated_usd) amount from (
        """ + CreditMarketDispositions.WITHDRAWABLE_LOTS + """
          and p.course_cohort_id=o.course_cohort_id and p.order_id=o.id) lots
        ) eligible on true
        where o.course_cohort_id=? and o.organization_id=? and o.student_id=? and o.state='DELIVERED'
        group by o.id,d.kind,eligible.amount order by o.order_reference limit 100
        """, (rs, row) -> {
          BigDecimal amount = rs.getBigDecimal("amount_usd");
          String disposition = rs.getString(KIND);
          return new Purchase(rs.getString("order_reference"), credits(amount), credits(disposition == null ? BigDecimal.ZERO : amount),
              credits(rs.getBigDecimal("remaining")), rs.getBoolean("eligible"), disposition);
        }, scope.courseCohortId(), scope.organizationId(), student);
  }

  @Override
  public List<Source> sources(Scope scope) {
    return snapshot(scope, () -> jdbc.query("select s.*,p.funding_usd from llm.credit_funding_sources s"
        + " join llm.credit_source_positions p on p.source_id=s.id where s.course_cohort_id=? order by s.fifo_sequence",
        (rs, row) -> new Source(rs.getObject("id", UUID.class), rs.getString(KIND), rs.getObject("responsible_user_id", UUID.class),
            credits(rs.getBigDecimal("requested_usd")), credits(rs.getBigDecimal("funding_usd")), rs.getString("approval"),
            rs.getString("backing"), rs.getString("restriction_reason"), rs.getLong("version")), scope.courseCohortId()));
  }

  @Override
  public List<Movement> history(Scope scope, UUID student) {
    return snapshot(scope, () -> jdbc.query("select p.id,c.operation,p.dimension,p.delta_usd,p.created_at," + POSTING_DOMAIN
        + " from llm.credit_postings p"
        + " join llm.credit_commands c on c.id=p.command_id join llm.credit_lots l on l.id=p.lot_id"
        + " where p.course_cohort_id=? and (?::uuid is null or l.student_id=?) order by p.sequence desc limit 100",
        (rs, row) -> new Movement(rs.getObject("id", UUID.class), rs.getString("operation"), rs.getString("dimension"),
            credits(rs.getBigDecimal("delta_usd")), rs.getTimestamp("created_at").toInstant(), rs.getString("domain")),
        scope.courseCohortId(), student, student));
  }

  @Override
  public List<Policy> limits(Scope scope) {
    var policies = new CreditFundingPolicies(jdbc);
    return snapshot(scope, () -> jdbc.query("select p.* from llm.credit_funding_policies p where p.organization_id=?"
        + " and ((p.kind='COHORT' and p.subject_id=?) or exists(select 1 from llm.credit_funding_sources s"
        + " where s.course_cohort_id=? and s.backing_policy_id=p.id)) order by p.id", (rs, row) -> {
          UUID id = rs.getObject("id", UUID.class);
          UUID subject = rs.getObject("subject_id", UUID.class);
          String kind = rs.getString(KIND);
          BigDecimal limit = rs.getBigDecimal("limit_usd");
          BigDecimal used = policies.used(id, kind, subject);
          return new Policy(id, kind, subject, credits(limit), credits(used), credits(limit.subtract(used).max(BigDecimal.ZERO)),
              rs.getLong("version"));
        }, scope.organizationId(), scope.courseCohortId(), scope.courseCohortId()));
  }

  private <T> T snapshot(Scope scope, Supplier<T> read) {
    return reads.execute(status -> {
      if (!Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from llm.credit_economy_cohorts"
          + " where course_cohort_id=? and organization_id=?)", Boolean.class, scope.courseCohortId(), scope.organizationId()))) {
        throw new NoSuchElementException("Unknown credit economy");
      }
      return read.get();
    });
  }

  private static BigDecimal value(Map<String, Object> values, String key) {
    return (BigDecimal) values.get(key);
  }

  private static String credits(BigDecimal usd) {
    return CreditPresentationPolicy.convert(usd, RoundingMode.DOWN).exactCredits();
  }
}
