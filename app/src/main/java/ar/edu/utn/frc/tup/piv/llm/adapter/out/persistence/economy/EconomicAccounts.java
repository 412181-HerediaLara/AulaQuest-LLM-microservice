package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort.AccountOpening;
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

  EconomicAccounts(JdbcTemplate jdbcParam, EconomicSql sqlParam) {
    this.jdbc = jdbcParam;
    this.sql = sqlParam;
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
    var cut = opening(account).orElseThrow(() -> EconomicSql.failure(Reason.MISSING_CONFIGURATION));
    BigDecimal ceiling = account.kind() == EconomicAccount.Kind.STUDENT ? studentCeiling(account) : courseCeiling(account);
    BigDecimal reserved = jdbc.queryForObject("select coalesce(sum(amount_usd), 0)"
        + " from llm.gateway_economic_operations where account_id = ? and state <> 'RELEASED'",
        BigDecimal.class, account.id());
    if (ceiling.subtract(cut.historicalDebitUsd()).subtract(reserved).compareTo(required) < 0) {
      throw EconomicSql.failure(Reason.INSUFFICIENT_BALANCE);
    }
  }

  private Optional<AccountOpening> opening(EconomicAccount account) {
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
        .stream().findFirst().orElseThrow(() -> EconomicSql.failure(Reason.MISSING_CONFIGURATION));
  }

  private BigDecimal courseCeiling(EconomicAccount account) {
    BigDecimal total = jdbc.query("select total_usd from llm.course_ai_budget where course_cohort_id = ?"
        + " order by version desc limit 1", (rs, row) -> rs.getBigDecimal("total_usd"), account.courseCohortId())
        .stream().findFirst().orElseThrow(() -> EconomicSql.failure(Reason.MISSING_CONFIGURATION));
    BigDecimal protectedAssignments = jdbc.queryForObject("select coalesce(sum(allocated_usd), 0) from"
        + " (select distinct on (student_id) allocated_usd from llm.student_ai_allocation"
        + " where course_cohort_id = ? order by student_id, created_at desc, id desc) s",
        BigDecimal.class, account.courseCohortId());
    return total.subtract(protectedAssignments);
  }
}
