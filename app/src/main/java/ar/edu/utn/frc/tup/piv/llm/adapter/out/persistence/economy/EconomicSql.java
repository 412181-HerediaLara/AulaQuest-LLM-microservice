package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure.Reason;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits.CreditLedgerJournal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;

/** Primitivas ejecutadas dentro de la transacción del adapter. */
final class EconomicSql {
  /** Acceso JDBC del servicio. */
  private final JdbcTemplate jdbc;
  /** Apertura de atribución de cohortes gestionadas, bajo el mismo lock. */
  private final CreditLedgerJournal journal;

  EconomicSql(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
    this.journal = new CreditLedgerJournal(jdbcParam);
  }

  void lock(UUID course) {
    RowCallbackHandler ignore = rs -> { };
    jdbc.query("select pg_advisory_xact_lock(hashtextextended(?, 0))", ignore, course.toString());
    journal.prepare(course);
  }

  void lockPhysical(UUID operationId) {
    RowCallbackHandler ignore = rs -> { };
    jdbc.query("select pg_advisory_xact_lock(hashtextextended(?, 0))", ignore, "physical:" + operationId);
  }

  void requireFixedBacking(StoredEconomicOperation operation) {
    journal.requireFixedBacking(operation.command().account().courseCohortId(), operation.id(), operation.command().amountUsd());
  }

  void physicalEvent(UUID attemptId, String type) {
    jdbc.update("insert into llm.gateway_economic_events(attempt_id, event_type, generation, reference) values (?, ?, 0, ?)",
        attemptId, type, attemptId.toString());
  }

  Instant now() {
    return jdbc.queryForObject("select clock_timestamp()", Timestamp.class).toInstant();
  }

  void event(UUID operation, String type, long generation, String reference) {
    jdbc.update("insert into llm.gateway_economic_events(operation_id, event_type, generation, reference) values (?, ?, ?, ?)",
        operation, type, generation, reference);
  }

  static EconomicFailure failure(Reason reason) {
    return new EconomicFailure(reason);
  }
}
