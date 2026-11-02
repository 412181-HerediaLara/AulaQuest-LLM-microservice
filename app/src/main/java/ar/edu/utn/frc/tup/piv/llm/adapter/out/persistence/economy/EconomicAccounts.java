package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort.AccountOpening;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCostLedgerPort.Balance;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicAccount;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure.Reason;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.LogicalOperation;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;

/** Corte histórico inmutable. Lee asignaciones sin duplicar fondos. */
final class EconomicAccounts {
  /** Consultas de la base propia. */
  private final JdbcTemplate jdbc;
  /** Bloqueo compartido con asignaciones vigentes. */
  private final EconomicSql sql;
  /** Compromisos por fuente de las cohortes gestionadas. */
  private final CreditCommitments commitments;

  EconomicAccounts(JdbcTemplate jdbcParam, EconomicSql sqlParam) {
    this.jdbc = jdbcParam;
    this.sql = sqlParam;
    this.commitments = new CreditCommitments(jdbcParam);
  }

  void open(AccountOpening opening) {
    var account = opening.account();
    sql.lock(account.courseCohortId());
    if (opening.cutoff().isAfter(sql.now())) {
      throw EconomicSql.failure(Reason.INVALID_EVIDENCE);
    }
    jdbc.update("insert into llm.gateway_economic_accounts"
        + "(id, kind, course_cohort_id, student_id, cutoff, historical_debit_usd, evidence_reference)"
        + " values (?, ?, ?, ?, ?, ?, ?) on conflict (id) do nothing",
        account.id(), account.kind().name(), account.courseCohortId(), account.studentId(),
        Timestamp.from(opening.cutoff()), opening.historicalDebitUsd(), opening.evidenceReference());
    var existing = opening(account).orElseThrow(() -> EconomicSql.failure(Reason.MISSING_CONFIGURATION));
    if (!existing.account().equals(account)
        || !existing.cutoff().equals(opening.cutoff().truncatedTo(ChronoUnit.MICROS))
        || existing.historicalDebitUsd().compareTo(opening.historicalDebitUsd()) != 0
        || !existing.evidenceReference().equals(opening.evidenceReference())) {
      throw EconomicSql.failure(Reason.IDEMPOTENCY_CONFLICT);
    }
  }

  void requireCapacity(LogicalOperation operation) {
    requireAvailable(operation, operation.amountUsd());
  }

  void requireContinuation(LogicalOperation operation) {
    requireAvailable(operation, BigDecimal.ZERO);
  }

  private void requireAvailable(LogicalOperation operation, BigDecimal required) {
    var account = operation.account();
    requireAvailable(account, required);
  }

  void requireAvailable(EconomicAccount account, BigDecimal required) {
    var current = balance(account);
    if (!current.opened()) {
      throw EconomicSql.failure(Reason.MISSING_CONFIGURATION);
    }
    if (current.availableUsd().compareTo(required) < 0) {
      throw EconomicSql.failure(Reason.INSUFFICIENT_BALANCE);
    }
  }

  Balance balance(EconomicAccount account) {
    var usage = jdbc.query("select historical_debit_usd, settled_usd, reserved_usd"
        + " from llm.gateway_economic_account_usage where account_id = ?",
        (rs, row) -> new Balance(BigDecimal.ZERO, rs.getBigDecimal("historical_debit_usd"),
            rs.getBigDecimal("settled_usd"), rs.getBigDecimal("reserved_usd"), true), account.id())
        .stream().findFirst().orElse(new Balance(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, false));
    BigDecimal ceiling = account.kind() == EconomicAccount.Kind.STUDENT ? studentCeiling(account) : courseCeiling(account);
    return new Balance(ceiling, usage.historicalDebitUsd(), usage.settledUsd(), usage.reservedUsd(), usage.opened());
  }

  Optional<AccountOpening> opening(EconomicAccount account) {
    return jdbc.query("select kind, course_cohort_id, student_id, cutoff, historical_debit_usd, evidence_reference"
        + " from llm.gateway_economic_accounts where id = ?",
        (rs, row) -> new AccountOpening(new EconomicAccount(EconomicAccount.Kind.valueOf(rs.getString("kind")),
            rs.getObject("course_cohort_id", java.util.UUID.class), rs.getObject("student_id", java.util.UUID.class)),
            rs.getTimestamp("cutoff").toInstant(), rs.getBigDecimal("historical_debit_usd"), rs.getString("evidence_reference")),
        account.id()).stream().findFirst();
  }

  private BigDecimal studentCeiling(EconomicAccount account) {
    return jdbc.query("select allocated_usd from llm.student_ai_allocation"
        + " where course_cohort_id = ? and student_id = ? order by created_at desc, id desc limit 1",
        (rs, row) -> rs.getBigDecimal("allocated_usd"), account.courseCohortId(), account.studentId())
        .stream().findFirst().orElse(BigDecimal.ZERO);
  }

  private BigDecimal courseCeiling(EconomicAccount account) {
    var pool = coursePool(account.courseCohortId());
    return pool.total().subtract(pool.allocated()).subtract(pool.studentExcess()).subtract(pool.marketCommitted());
  }

  /** Datos del mismo ledger, leídos bajo el lock de cohorte del llamador.
   * @param course cohorte
   * @return financiación vigente */
  CourseFunding coursePool(java.util.UUID course) {
    var budget = jdbc.query("select version,total_usd from llm.course_ai_budget where course_cohort_id = ?"
        + " order by version desc limit 1", (rs, row) -> new CourseTotal(rs.getInt("version"), rs.getBigDecimal("total_usd")), course)
        .stream().findFirst().orElse(new CourseTotal(0, BigDecimal.ZERO));
    BigDecimal protectedAssignments = jdbc.queryForObject("select coalesce(sum(allocated_usd), 0) from"
        + " (select distinct on (student_id) allocated_usd from llm.student_ai_allocation"
        + " where course_cohort_id = ? order by student_id, created_at desc, id desc) s",
        BigDecimal.class, course);
    BigDecimal excess = jdbc.queryForObject("""
        select coalesce(sum(greatest(u.committed_usd - coalesce(s.allocated_usd, 0), 0)), 0)
        from llm.gateway_economic_account_usage u
        left join lateral (select allocated_usd from llm.student_ai_allocation
          where course_cohort_id = u.course_cohort_id and student_id = u.student_id
          order by created_at desc, id desc limit 1) s on true
        where u.course_cohort_id = ? and u.kind = 'STUDENT'
        """, BigDecimal.class, course);
    boolean managed = commitments.managed(course);
    return new CourseFunding(budget.version(), budget.total(), protectedAssignments,
        managed ? commitments.excess(course) : excess, managed ? commitments.market(course) : BigDecimal.ZERO);
  }

  BigDecimal distributable(java.util.UUID course) {
    var available = balance(new EconomicAccount(EconomicAccount.Kind.COURSE, course, null)).availableUsd();
    return commitments.managed(course) ? available.min(commitments.distributable(course)) : available;
  }

  BigDecimal studentDebt(EconomicAccount account) {
    return commitments.managed(account.courseCohortId())
        ? commitments.studentExcess(account.courseCohortId()).getOrDefault(account.studentId(), BigDecimal.ZERO)
        : balance(account).availableUsd().negate().max(BigDecimal.ZERO);
  }

  record CourseFunding(int version, BigDecimal total, BigDecimal allocated, BigDecimal studentExcess,
      BigDecimal marketCommitted) { }

  private record CourseTotal(int version, BigDecimal total) { }
}
