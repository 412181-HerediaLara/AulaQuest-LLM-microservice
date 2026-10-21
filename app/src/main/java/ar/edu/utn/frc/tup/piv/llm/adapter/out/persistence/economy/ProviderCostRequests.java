package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCostLedgerPort.Admission;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCostLedgerPort.Claim;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCostLedgerPort.Request;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicAccount;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure.Reason;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

/** Sobres bajo lock de cohorte. El permiso no se renueva ni habilita replay. */
final class ProviderCostRequests {
  /** Lease compatible con la frontera técnica existente. */
  private static final Duration MAX_LEASE = Duration.ofMinutes(5);
  /** Recuperación acotada como los demás puertos. */
  private static final int MAX_BATCH = 500;
  /** Adaptación JDBC independiente del ordinal. */
  private static final RowMapper<Stored> REQUEST_ROW = (rs, row) -> map(rs);
  /** Consulta calificada para materializar el pagador. */
  private static final String SELECT = """
      select r.*, a.kind, a.course_cohort_id, a.student_id
      from llm.gateway_economic_requests r join llm.gateway_economic_accounts a on a.id = r.account_id
      """;
  /** Base propia, transacción del ledger. */
  private final JdbcTemplate jdbc;
  /** Locks y reloj autoritativo. */
  private final EconomicSql sql;
  /** Capacidad vigente compartida con FIXED. */
  private final EconomicAccounts accounts;

  ProviderCostRequests(JdbcTemplate jdbcParam, EconomicSql sqlParam, EconomicAccounts accountsParam) {
    jdbc = jdbcParam;
    sql = sqlParam;
    accounts = accountsParam;
  }

  Admission begin(Request command) {
    sql.lock(command.account().courseCohortId());
    var key = command.key();
    var previous = jdbc.query(SELECT + " where r.caller = ? and r.operation = ? and r.idempotency_key = ?",
        REQUEST_ROW, key.caller(), key.operation(), key.idempotencyKey());
    if (!previous.isEmpty()) {
      Stored original = previous.getFirst();
      if (!original.account().equals(command.account()) || !original.fingerprint().equals(key.fingerprint())
          || !original.domain().equals(command.attribution().domain().wire())
          || !Objects.equals(original.userId(), command.attribution().userId())) {
        throw EconomicSql.failure(Reason.IDEMPOTENCY_CONFLICT);
      }
      return new Admission(original.id(), null);
    }
    Instant now = sql.now();
    Instant deadline = command.terms().deadline();
    if (!deadline.isAfter(now) || deadline.isAfter(now.plus(MAX_LEASE))) {
      throw EconomicSql.failure(Reason.STALE_CLAIM);
    }
    accounts.requireAvailable(command.account(), command.terms().maximumUsd().add(command.terms().minimumAvailableUsd()));
    UUID id = UUID.randomUUID();
    UUID token = UUID.randomUUID();
    jdbc.update("""
        insert into llm.gateway_economic_requests
          (id, account_id, caller, operation, idempotency_key, fingerprint, domain, attributed_user_id,
           request_id, traceparent, claim_token, initial_reserve_usd, remaining_reserve_usd, minimum_available_usd, deadline)
        values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """, id, command.account().id(), key.caller(), key.operation(), key.idempotencyKey(), key.fingerprint(),
        command.attribution().domain().wire(), command.attribution().userId(), command.trace().requestId(),
        command.trace().traceparent(), token, command.terms().maximumUsd(), command.terms().maximumUsd(),
        command.terms().minimumAvailableUsd(), Timestamp.from(deadline));
    return new Admission(id, new Claim(id, token));
  }

  Stored lock(Claim claim, boolean requireLive) {
    var initial = find(claim.requestId());
    sql.lock(initial.account().courseCohortId());
    var stored = jdbc.query(SELECT + " where r.id = ? for update of r", REQUEST_ROW, claim.requestId()).getFirst();
    if (!stored.token().equals(claim.token())) {
      throw EconomicSql.failure(Reason.STALE_CLAIM);
    }
    if (requireLive && (stored.closed() || !stored.deadline().isAfter(sql.now()))) {
      throw EconomicSql.failure(stored.closed() ? Reason.OPERATION_CLOSED : Reason.STALE_CLAIM);
    }
    return stored;
  }

  Stored find(UUID id) {
    return jdbc.query(SELECT + " where r.id = ?", REQUEST_ROW, id).stream().findFirst()
        .orElseThrow(() -> EconomicSql.failure(Reason.MISSING_CONFIGURATION));
  }

  void transfer(Stored request, BigDecimal maximum) {
    BigDecimal extra = maximum.subtract(request.remaining()).max(BigDecimal.ZERO);
    accounts.requireAvailable(request.account(), extra.add(request.minimum()));
    jdbc.update("update llm.gateway_economic_requests set remaining_reserve_usd = ? where id = ?",
        request.remaining().subtract(maximum).max(BigDecimal.ZERO), request.id());
  }

  BigDecimal capacity(Claim claim) {
    var request = lock(claim, true);
    return accounts.balance(request.account()).availableUsd().add(request.remaining())
        .subtract(request.minimum()).max(BigDecimal.ZERO);
  }

  void finish(Claim claim) {
    var stored = lock(claim, false);
    if (!stored.closed()) {
      jdbc.update("update llm.gateway_economic_requests set remaining_reserve_usd = 0, closed_at = clock_timestamp() where id = ?",
          stored.id());
    }
  }

  List<Stored> expired(int limit) {
    if (limit < 1 || limit > MAX_BATCH) {
      throw new IllegalArgumentException("Lote de recuperación fuera de cota");
    }
    return jdbc.query(SELECT + " where r.closed_at is null and r.deadline <= clock_timestamp()"
        + " order by a.course_cohort_id, r.id limit ?", REQUEST_ROW, limit);
  }

  private static Stored map(ResultSet rs) throws SQLException {
    return new Stored(rs.getObject("id", UUID.class),
        new EconomicAccount(EconomicAccount.Kind.valueOf(rs.getString("kind")),
            rs.getObject("course_cohort_id", UUID.class), rs.getObject("student_id", UUID.class)),
        rs.getObject("claim_token", UUID.class),
        new Identity(rs.getString("fingerprint"), rs.getString("domain"), rs.getObject("attributed_user_id", UUID.class)),
        new Funds(rs.getBigDecimal("remaining_reserve_usd"), rs.getBigDecimal("minimum_available_usd")),
        new Timing(rs.getTimestamp("deadline").toInstant(), rs.getTimestamp("closed_at") != null));
  }

  /** @param id solicitud
   * @param account pagador
   * @param token capacidad privada
   * @param identity contenido original
   * @param funds sobre remanente y mínimo
   * @param timing plazo y cierre */
  record Stored(UUID id, EconomicAccount account, UUID token, Identity identity, Funds funds, Timing timing) {
    String fingerprint() {
      return identity.fingerprint();
    }
    String domain() {
      return identity.domain();
    }
    UUID userId() {
      return identity.userId();
    }
    BigDecimal remaining() {
      return funds.remaining();
    }
    BigDecimal minimum() {
      return funds.minimum();
    }
    Instant deadline() {
      return timing.deadline();
    }
    boolean closed() {
      return timing.closed();
    }
  }

  /** @param fingerprint contenido idempotente
   * @param domain propósito original
   * @param userId atribución */
  private record Identity(String fingerprint, String domain, UUID userId) { }

  /** @param remaining reserva no expuesta
   * @param minimum mínimo de admisión */
  private record Funds(BigDecimal remaining, BigDecimal minimum) { }

  /** @param deadline fin del permiso
   * @param closed cierre definitivo */
  private record Timing(Instant deadline, boolean closed) { }
}
