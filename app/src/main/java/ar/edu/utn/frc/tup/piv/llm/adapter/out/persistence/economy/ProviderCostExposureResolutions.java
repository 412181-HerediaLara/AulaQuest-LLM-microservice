package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditLoggingPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ExposureResolutionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure.Reason;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.LogicalOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.ReservationState;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Libera por decisión administrativa la retención de una operación
 * PROVIDER_COST EXPOSED sin usage, en la transacción del adapter y bajo el
 * lock de cohorte. Nunca inserta entries (son solo consumo) ni toca
 * ai_call_log: no hay consumo inventado y la incertidumbre se conserva.
 * TRACKING y MANAGED se proyectan por triggers al bajar held_usd. */
final class ProviderCostExposureResolutions {
  /** Prefijo de la referencia de cierre de la operación. */
  static final String REFERENCE_PREFIX = "institutional-loss:";
  /** Evento de auditoría de la decisión. */
  static final String EVENT = "INSTITUTIONAL_LOSS_RESOLVED";
  /** Acción de auditoría de la decisión. */
  static final String AUDIT_ACTION = "economy.exposure.institutional-loss";
  /** Estado de un intento despachado todavía sin evidencia. */
  private static final String AUTHORIZED = "AUTHORIZED";
  /** Columna de la organización dueña de la cuenta. */
  private static final String ORGANIZATION = "organization_id";
  /** Columna de la cohorte de la cuenta. */
  private static final String COHORT = "course_cohort_id";
  /** Resolución con la organización y la cohorte de su cuenta. */
  private static final String SELECT = """
      select x.*, a.organization_id, a.course_cohort_id
      from llm.gateway_economic_exposure_resolutions x
      join llm.gateway_economic_accounts a on a.id = x.account_id
      """;
  /** JDBC de la transacción del comando. */
  private final JdbcTemplate jdbc;
  /** Primitivas, reloj y eventos. */
  private final EconomicSql sql;
  /** Lock y cierre de operaciones. */
  private final EconomicOperations operations;
  /** Auditoría en la misma transacción que libera el dinero. */
  private final AuditLoggingPort audit;
  /** Serialización del detalle de auditoría, la de la aplicación. */
  private final ObjectMapper mapper;

  ProviderCostExposureResolutions(JdbcTemplate jdbcParam, EconomicSql sqlParam, EconomicOperations operationsParam,
      AuditLoggingPort auditParam, ObjectMapper mapperParam) {
    jdbc = jdbcParam;
    sql = sqlParam;
    operations = operationsParam;
    audit = auditParam;
    mapper = mapperParam;
  }

  ExposureResolutionPort.Resolution resolve(ExposureResolutionPort.Command command) {
    if (audit == null || mapper == null) {
      // Sin auditoría ni su serializador no se libera dinero: falla cerrada.
      throw EconomicSql.failure(Reason.PERSISTENCE_UNAVAILABLE);
    }
    String fingerprint = fingerprint(command);
    var replay = byKey(command.decision().idempotencyKey());
    if (replay.isPresent()) {
      return replayed(replay.get(), command, fingerprint);
    }
    // Pertenencia sin lock: una operación ajena nunca bloquea otra cohorte.
    var owner = owner(command.operationId()).filter(found -> found.scope().owns(command))
        .orElseThrow(() -> EconomicSql.failure(Reason.MISSING_CONFIGURATION));
    var operation = operations.lock(command.operationId());
    replay = byKey(command.decision().idempotencyKey());
    if (replay.isPresent()) {
      return replayed(replay.get(), command, fingerprint);
    }
    requireResolvable(operation, command);
    requireClosedRequest(owner.request());
    var attempts = attempts(operation.id());
    BigDecimal released = requireUnknownExposure(attempts);
    UUID id = UUID.randomUUID();
    var decision = command.decision();
    var actor = command.actor();
    jdbc.update("""
        insert into llm.gateway_economic_exposure_resolutions
          (id, operation_id, account_id, request_id, decision, released_usd, expected_generation, actor_user_id,
           reason, evidence_reference, idempotency_key, fingerprint, correlation_request_id, traceparent)
        values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """, id, operation.id(), owner.account(), owner.request(), ExposureResolutionPort.INSTITUTIONAL_LOSS,
        released, command.expectedGeneration(), actor.userId(), decision.reason(), decision.evidenceReference(),
        decision.idempotencyKey(), fingerprint, actor.requestId(), actor.traceparent());
    for (Attempt attempt : attempts) {
      jdbc.update("update llm.gateway_economic_attempt_balances set held_usd = 0 where attempt_id = ? and held_usd > 0",
          attempt.id());
    }
    sql.event(operation.id(), EVENT, operation.claim().generation(), id.toString());
    operations.close(operation, ReservationState.RELEASED, REFERENCE_PREFIX + id, null);
    // El replay no reaudita: la decisión ya quedó junto con el dinero.
    audit.record(AUDIT_ACTION, "gateway-economic-operation", operation.id(),
        CallerIdentity.ofUser(actor.userId(), actor.requestId(), actor.traceparent()),
        details(command, id, released));
    return byKey(decision.idempotencyKey()).map(row -> row.resolution(false))
        .orElseThrow(() -> EconomicSql.failure(Reason.PERSISTENCE_UNAVAILABLE));
  }

  private String details(ExposureResolutionPort.Command command, UUID id, BigDecimal released) {
    var details = new LinkedHashMap<String, String>();
    details.put(COHORT, command.courseCohortId().toString());
    details.put("resolution_id", id.toString());
    details.put("decision", ExposureResolutionPort.INSTITUTIONAL_LOSS);
    details.put("released_usd", released.toPlainString());
    try {
      return mapper.writeValueAsString(details);
    } catch (JsonProcessingException failure) {
      throw new EconomicFailure(Reason.PERSISTENCE_UNAVAILABLE, failure);
    }
  }

  private Optional<Owner> owner(UUID operation) {
    return jdbc.query("""
        select o.account_id, o.billing_request_id, a.organization_id, a.course_cohort_id
        from llm.gateway_economic_operations o join llm.gateway_economic_accounts a on a.id = o.account_id
        where o.id = ?
        """, (rs, row) -> new Owner(rs.getObject("account_id", UUID.class), rs.getObject("billing_request_id", UUID.class),
        scope(rs)), operation).stream().findFirst();
  }

  private void requireResolvable(StoredEconomicOperation operation, ExposureResolutionPort.Command command) {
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

  // Con un conteo conocido corresponde liquidar, no asumir una pérdida.
  private static BigDecimal requireUnknownExposure(List<Attempt> attempts) {
    BigDecimal held = BigDecimal.ZERO;
    for (Attempt attempt : attempts) {
      if (AUTHORIZED.equals(attempt.state())) {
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
    return jdbc.query(SELECT + " where x.idempotency_key = ?", (rs, row) -> map(rs), key).stream().findFirst();
  }

  // Una clave de otra cohorte u organización responde como inexistente.
  private static ExposureResolutionPort.Resolution replayed(Row row, ExposureResolutionPort.Command command,
      String fingerprint) {
    if (!row.scope().owns(command)) {
      throw EconomicSql.failure(Reason.MISSING_CONFIGURATION);
    }
    if (!row.fingerprint().equals(fingerprint)) {
      throw EconomicSql.failure(Reason.IDEMPOTENCY_CONFLICT);
    }
    return row.resolution(true);
  }

  static String fingerprint(ExposureResolutionPort.Command command) {
    var decision = command.decision();
    String canonical = String.join("\n", command.organizationId().toString(), command.courseCohortId().toString(),
        command.operationId().toString(), Long.toString(command.expectedGeneration()),
        command.actor().userId().toString(), decision.reason(), decision.evidenceReference());
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException("SHA-256 requerido por Java", impossible);
    }
  }

  private static Scope scope(ResultSet rs) throws SQLException {
    return new Scope(rs.getObject(ORGANIZATION, UUID.class), rs.getObject(COHORT, UUID.class));
  }

  private static Row map(ResultSet rs) throws SQLException {
    var authorship = new ExposureResolutionPort.Authorship(rs.getObject("actor_user_id", UUID.class),
        rs.getString("reason"), rs.getString("evidence_reference"), rs.getTimestamp("created_at").toInstant());
    return new Row(new ExposureResolutionPort.Resolution(rs.getObject("id", UUID.class),
        rs.getObject("operation_id", UUID.class), rs.getString("decision"), rs.getBigDecimal("released_usd"),
        authorship, false), rs.getString("fingerprint"), scope(rs));
  }

  /** @param stored resolución persistida
   * @param fingerprint huella del comando original
   * @param scope organización y cohorte de la cuenta */
  private record Row(ExposureResolutionPort.Resolution stored, String fingerprint, Scope scope) {
    ExposureResolutionPort.Resolution resolution(boolean replay) {
      return new ExposureResolutionPort.Resolution(stored.id(), stored.operationId(), stored.decision(),
          stored.releasedUsd(), stored.authorship(), replay);
    }
  }

  /** @param organization organización dueña de la cuenta
   * @param cohort cohorte de la cuenta */
  private record Scope(UUID organization, UUID cohort) {
    boolean owns(ExposureResolutionPort.Command command) {
      return command.organizationId().equals(organization) && command.courseCohortId().equals(cohort);
    }
  }

  /** @param account cuenta pagadora
   * @param request solicitud agrupadora
   * @param scope organización y cohorte de la cuenta */
  private record Owner(UUID account, UUID request, Scope scope) { }

  /** @param id intento físico
   * @param state estado del intento
   * @param usageKnown algún conteo reportado
   * @param held retención vigente */
  private record Attempt(UUID id, String state, boolean usageKnown, BigDecimal held) { }
}
