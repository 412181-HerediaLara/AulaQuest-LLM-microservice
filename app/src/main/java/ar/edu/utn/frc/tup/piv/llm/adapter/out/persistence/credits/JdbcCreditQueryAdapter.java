package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.credits;

import ar.edu.utn.frc.tup.piv.llm.application.model.credits.CreditReadModel;
import ar.edu.utn.frc.tup.piv.llm.application.model.credits.CreditReadModel.Account;
import ar.edu.utn.frc.tup.piv.llm.application.model.credits.CreditReadModel.Finance;
import ar.edu.utn.frc.tup.piv.llm.application.model.credits.CreditReadModel.Movement;
import ar.edu.utn.frc.tup.piv.llm.application.model.credits.CreditReadModel.Origin;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCostLedgerPort.Balance;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicAccount;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CreditHistoryQuery;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Lecturas de corta duración: MVCC, sin advisory locks ni comandos anidados del ledger. */
@Repository
public class JdbcCreditQueryAdapter implements CreditQueryPort {
  /** Límite técnico de transacción de reporte. */
  private static final int READ_TIMEOUT = 10;
  /** Cuenta aplicada antes de agregar o paginar. */
  private final NamedParameterJdbcTemplate jdbc;
  /** Snapshot por respuesta, nunca por sesión frontend. */
  private final TransactionTemplate reads;

  /** @param jdbcParam base propia
   * @param manager coordinador existente */
  public JdbcCreditQueryAdapter(NamedParameterJdbcTemplate jdbcParam, PlatformTransactionManager manager) {
    jdbc = jdbcParam;
    reads = new TransactionTemplate(manager);
    reads.setReadOnly(true);
    reads.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    reads.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    reads.setTimeout(READ_TIMEOUT);
  }

  /** {@inheritDoc} */
  @Override
  public CreditReadModel.Summary summary(Account account, ConsumptionFilter period) {
    return read(() -> {
      var params = account(account);
      params.addValue("from", Timestamp.from(period.fromInstant()));
      params.addValue("until", Timestamp.from(period.toExclusiveInstant()));
      var balance = jdbc.queryForObject(CreditSummarySql.BALANCE, params, (rs, row) -> new Finance(
          new Balance(rs.getBigDecimal("allocated"), rs.getBigDecimal("historical"),
              rs.getBigDecimal("settled"), rs.getBigDecimal("reserved"), rs.getBoolean("opened")),
          rs.getString("initialization"), null, null, false, false, 0));
      var finance = jdbc.queryForObject(CreditSummarySql.TOTALS, params, (rs, row) -> new Finance(
          balance.balance(), balance.initialization(), rs.getBigDecimal("top_ups"), rs.getBigDecimal("adjustments"),
          rs.getBoolean("estimated"), rs.getBoolean("partial"), rs.getLong("pending")));
      var usage = jdbc.queryForObject(CreditSummarySql.USAGE, params, (rs, row) -> new CreditReadModel.Usage(
          rs.getLong("attempts"), rs.getObject("input", Long.class), rs.getObject("output", Long.class),
          rs.getLong("known_input"), rs.getLong("known_output"), rs.getBoolean("estimates"), rs.getBoolean("legacy"),
          rs.getLong("partial"), rs.getLong("unknown"), rs.getLong("pending")));
      return new CreditReadModel.Summary(account, now(), finance, usage);
    });
  }

  /** {@inheritDoc} */
  @Override
  public CreditReadModel.History history(CreditHistoryQuery query) {
    return read(() -> historyWithin(query));
  }

  private CreditReadModel.History historyWithin(CreditHistoryQuery query) {
    Instant now = now();
    String binding = CreditPageCursor.binding(query.course() + "|" + query.student() + "|" + query.view()
        + "|" + query.period() + "|" + query.attempt() + "|" + query.operation());
    var position = CreditPageCursor.decode(query.cursor(), binding, now);
    var params = account(new Account(query.course(), query.student()));
    params.addValue("watermark", Timestamp.from(position.watermark()));
    String where = historyFilters(query, params);
    String source = "select * from (" + CreditHistorySql.select(query.view()) + ") h where at<=:watermark" + where;
    if (position.id() != null) {
      params.addValue("after_id", position.id()).addValue("after_at", Timestamp.from(position.at()));
      Integer count = jdbc.queryForObject("select count(*) from (" + source
          + ") matching where row_id=:after_id and at=:after_at", params, Integer.class);
      if (count == null || count != 1) {
        throw CreditPageCursor.invalid();
      }
      source += " and (at<:after_at or (at=:after_at and row_id<:after_id))";
    }
    params.addValue("limit", query.limit() + 1);
    List<Movement> rows = jdbc.query(source + " order by at desc,row_id desc limit :limit",
        params, (rs, row) -> movement(rs));
    boolean more = rows.size() > query.limit();
    var page = more ? List.copyOf(rows.subList(0, query.limit())) : List.copyOf(rows);
    String next = more ? CreditPageCursor.encode(binding, new CreditPageCursor.Position(
        position.watermark(), page.getLast().at(), page.getLast().id())) : null;
    return new CreditReadModel.History(now, page, next);
  }

  private static String historyFilters(CreditHistoryQuery query, MapSqlParameterSource params) {
    String sql = "";
    if (query.period() != null) {
      params.addValue("from", Timestamp.from(query.period().fromInstant()));
      params.addValue("until", Timestamp.from(query.period().toExclusiveInstant()));
      sql += " and at>=:from and at<:until";
    }
    if (query.attempt() != null) {
      params.addValue("attempt", query.attempt());
      sql += " and attempt_id=:attempt";
    }
    if (query.operation() != null) {
      params.addValue("operation", query.operation());
      sql += " and operation_id=:operation";
    }
    return sql;
  }

  private static Movement movement(ResultSet rs) throws SQLException {
    Timestamp closed = rs.getTimestamp("closed_at");
    return new Movement(rs.getString("row_id"), rs.getTimestamp("at").toInstant(), rs.getString("kind"),
        rs.getBigDecimal("posted"), rs.getBigDecimal("original"), rs.getBigDecimal("held"),
        closed == null ? null : closed.toInstant(), rs.getString("quality"), rs.getBoolean("late"),
        new Origin(rs.getObject("attempt_id", UUID.class), rs.getObject("operation_id", UUID.class), rs.getString("source"),
            rs.getObject("actor_id", UUID.class), rs.getString("request_id"), rs.getString("traceparent")));
  }

  private static MapSqlParameterSource account(Account account) {
    UUID id = new EconomicAccount(EconomicAccount.Kind.STUDENT, account.course(), account.student()).id();
    return new MapSqlParameterSource("course", account.course()).addValue("student", account.student()).addValue("account", id);
  }

  private Instant now() {
    return jdbc.queryForObject("select statement_timestamp()", new MapSqlParameterSource(), Timestamp.class).toInstant();
  }

  private <T> T read(Supplier<T> body) {
    return reads.execute(status -> body.get());
  }
}
