package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditLoggingPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ExposureResolutionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure.Reason;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.LogicalOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.ReservationState;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Libera, por decisión administrativa explícita, la retención de una operación PROVIDER_COST
 * EXPOSED sin usage. Corre dentro de la transacción del adapter, bajo el lock de cohorte.
 *
 * <p>Nunca inserta entries (no hay consumo inventado) ni toca ai_call_log (la incertidumbre del
 * intento se conserva). La proyección TRACKING/MANAGED se actualiza por los triggers y el journal
 * existentes al bajar {@code held_usd}. */
final class ProviderCostExposureResolutions {
  /** Prefijo de la referencia de cierre de la operación. */
  static final String REFERENCE_PREFIX = "institutional-loss:";
  /** Evento de auditoría de la decisión. */
  static final String EVENT = "INSTITUTIONAL_LOSS_RESOLVED";
  /** Acción de auditoría de la decisión. */
  static final String AUDIT_ACTION = "economy.exposure.institutional-loss";
  /** Selección completa de una resolución. */
  private static final String SELECT = "select * from llm.gateway_economic_exposure_resolutions";
  /** JDBC de la transacción del comando. */
  private final JdbcTemplate jdbc;
  /** Primitivas, reloj y eventos. */
  private final EconomicSql sql;
  /** Lock y cierre de operaciones. */
  private final EconomicOperations operations;
  /** Auditoría en la misma transacción que libera el dinero. */
  private final AuditLoggingPort audit;

  ProviderCostExposureResolutions(JdbcTemplate jdbcParam, EconomicSql sqlParam, EconomicOperations operationsParam,
      AuditLoggingPort auditParam) {
    jdbc = jdbcParam;
    sql = sqlParam;
    operations = operationsParam;
    audit = auditParam;
  }

  ExposureResolutionPort.Resolution resolve(ExposureResolutionPort.Command command) {
    if (audit == null) {
      // Sin auditoría no se libera dinero: falla cerrada antes de tocar el ledger.
      throw EconomicSql.failure(Reason.PERSISTENCE_UNAVAILABLE);
    }
    String fingerprint = fingerprint(command);
    var replay = byKey(command.idempotencyKey());
    if (replay.isPresent()) {
      return replayed(replay.get(), fingerprint);
    }
    var operation = operations.lock(command.operationId());
    replay = byKey(command.idempotencyKey());
    if (replay.isPresent()) {
      return replayed(replay.get(), fingerprint);
    }
    var owner = owner(operation.id());
    requireResolvable(operation, owner, command);
    requireClosedRequest(owner.request());
    var attempts = attempts(operation.id());
    BigDecimal released = requireUnknownExposure(attempts);
    UUID id = UUID.randomUUID();
    jdbc.update("""
        insert into llm.gateway_economic_exposure_resolutions
          (id, operation_id, account_id, request_id, decision, released_usd, expected_generation, actor_user_id,
           reason, evidence_reference, idempotency_key, fingerprint, correlation_request_id, traceparent)
        values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """, id, operation.id(), owner.account(), owner.request(), ExposureResolutionPort.INSTITUTIONAL_LOSS,
        released, command.expectedGeneration(), command.actorUserId(), command.reason(), command.evidenceReference(),
        command.idempotencyKey(), fingerprint, command.correlationRequestId(), command.traceparent());
    for (Attempt attempt : attempts) {
      jdbc.update("update llm.gateway_economic_attempt_balances set held_usd = 0 where attempt_id = ? and held_usd > 0",
          attempt.id());
    }
    sql.event(operation.id(), EVENT, operation.claim().generation(), id.toString());
    operations.close(operation, ReservationState.RELEASED, REFERENCE_PREFIX + id, null);
    // El replay no vuelve a auditar: la decisión ya quedó registrada junto con el dinero liberado.
    audit.record(AUDIT_ACTION, "gateway-economic-operation", operation.id(),
        CallerIdentity.ofUser(command.actorUserId(), command.correlationRequestId(), command.traceparent()),
        "{\"course_cohort_id\":\"" + command.courseCohortId() + "\",\"resolution_id\":\"" + id
            + "\",\"decision\":\"" + ExposureResolutionPort.INSTITUTIONAL_LOSS + "\",\"released_usd\":\""
            + released.toPlainString() + "\"}");
    return byKey(command.idempotencyKey()).map(row -> row.resolution(false))
        .orElseThrow(() -> EconomicSql.failure(Reason.PERSISTENCE_UNAVAILABLE));
  }

  private Owner owner(UUID operation) {
    return jdbc.queryForObject("""
        select o.account_id, o.billing_request_id, a.organization_id
        from llm.gateway_economic_operations o join llm.gateway_economic_accounts a on a.id = o.account_id
        where o.id = ?
        """, (rs, row) -> new Owner(rs.getObject("account_id", UUID.class), rs.getObject("billing_request_id", UUID.class),
        rs.getObject("organization_id", UUID.class)), operation);
  }

  // Otra cohorte u otra organización se responden igual que una operación inexistente (404).
  private void requireResolvable(StoredEconomicOperation operation, Owner owner, ExposureResolutionPort.Command command) {
    if (!operation.command().account().courseCohortId().equals(command.courseCohortId())
        || !command.organizationId().equals(owner.organization())) {
      throw EconomicSql.failure(Reason.MISSING_CONFIGURATION);
    }
    if (operation.command().terms().mode() != LogicalOperation.SettlementMode.PROVIDER_COST
        || operation.state() != ReservationState.EXPOSED) {
      throw EconomicSql.failure(Reason.OPERATION_CLOSED);
    }
    if (operation.claim().generation() != command.expectedGeneration()) {
      throw EconomicSql.failure(Reason.STALE_CLAIM);
    }
    if (operation.expiresAt().isAfter(sql.now())) {
      throw EconomicSql.failure(Reason.ATTEMPT_IN_FLIGHT);
    }
  }

  private void requireClosedRequest(UUID requestId) {
    var closed = jdbc.queryForList("select closed_at is not null from llm.gateway_economic_requests where id = ?",
        Boolean.class, requestId);
    if (closed.isEmpty() || !Boolean.TRUE.equals(closed.getFirst())) {
      throw EconomicSql.failure(Reason.ATTEMPT_IN_FLIGHT);
    }
  }

  private List<Attempt> attempts(UUID operation) {
    return jdbc.query("""
        select l.id, l.attempt_state, l.input_tokens, l.output_tokens, b.held_usd
        from llm.ai_call_log l join llm.gateway_economic_attempt_balances b on b.attempt_id = l.id
        where l.economic_operation_id = ? order by l.id for update of b
        """, (rs, row) -> new Attempt(rs.getObject("id", UUID.class), rs.getString("attempt_state"),
        rs.getObject("input_tokens", Integer.class) != null || rs.getObject("output_tokens", Integer.class) != null,
        rs.getBigDecimal("held_usd")), operation);
  }

  // Con cualquier conteo conocido hay evidencia: corresponde liquidarla, no asumirla como pérdida.
  private static BigDecimal requireUnknownExposure(List<Attempt> attempts) {
    BigDecimal held = BigDecimal.ZERO;
    for (Attempt attempt : attempts) {
      if ("AUTHORIZED".equals(attempt.state())) {
        throw EconomicSql.failure(Reason.ATTEMPT_IN_FLIGHT);
      }
      if (attempt.held().signum() > 0) {
        if (attempt.usageKnown()) {
          throw EconomicSql.failure(Reason.INVALID_EVIDENCE);
        }
        held = held.add(attempt.held());
      }
    }
    if (held.signum() <= 0) {
      throw EconomicSql.failure(Reason.OPERATION_CLOSED);
    }
    return held;
  }

  private Optional<Row> byKey(UUID key) {
    return jdbc.query(SELECT + " where idempotency_key = ?", ProviderCostExposureResolutions::map, key)
        .stream().findFirst();
  }

  private static ExposureResolutionPort.Resolution replayed(Row row, String fingerprint) {
    if (!row.fingerprint().equals(fingerprint)) {
      throw EconomicSql.failure(Reason.IDEMPOTENCY_CONFLICT);
    }
    return row.resolution(true);
  }

  static String fingerprint(ExposureResolutionPort.Command command) {
    String canonical = String.join("\n", command.organizationId().toString(), command.courseCohortId().toString(),
        command.operationId().toString(),
        Long.toString(command.expectedGeneration()), command.actorUserId().toString(), command.reason(),
        command.evidenceReference());
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException("SHA-256 requerido por Java", impossible);
    }
  }

  private static Row map(ResultSet rs, int row) throws SQLException {
    return new Row(new ExposureResolutionPort.Resolution(rs.getObject("id", UUID.class),
        rs.getObject("operation_id", UUID.class), rs.getObject("account_id", UUID.class), rs.getString("decision"),
        rs.getBigDecimal("released_usd"), rs.getObject("actor_user_id", UUID.class), rs.getString("reason"),
        rs.getString("evidence_reference"), rs.getTimestamp("created_at").toInstant(), false),
        rs.getString("fingerprint"));
  }

  /** @param stored resolución persistida
   * @param fingerprint huella del comando original */
  private record Row(ExposureResolutionPort.Resolution stored, String fingerprint) {
    ExposureResolutionPort.Resolution resolution(boolean replay) {
      return new ExposureResolutionPort.Resolution(stored.id(), stored.operationId(), stored.accountId(),
          stored.decision(), stored.releasedUsd(), stored.actorUserId(), stored.reason(), stored.evidenceReference(),
          stored.createdAt(), replay);
    }
  }

  /** @param account cuenta pagadora
   * @param request solicitud agrupadora
   * @param organization organización dueña de la cuenta */
  private record Owner(UUID account, UUID request, UUID organization) { }

  /** @param id intento físico
   * @param state estado del intento
   * @param usageKnown algún conteo reportado
   * @param held retención vigente */
  private record Attempt(UUID id, String state, boolean usageKnown, BigDecimal held) { }
}
