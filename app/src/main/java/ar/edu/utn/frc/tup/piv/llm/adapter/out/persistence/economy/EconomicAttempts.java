package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ResourceChangedSignals;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AiCallLogRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort.Attempt;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicClaim;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PhysicalAttemptPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure.Reason;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PhysicalEvidence;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.ReservationState;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.TokenUsage;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.LogicalOperation;
import java.sql.Timestamp;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

/** Frontera durable anterior al SDK. No invoca proveedores en transacciones. */
final class EconomicAttempts {
  /** Una identidad única debe afectar exactamente una fila. */
  private static final int EXPECTED_UPDATED_ROWS = 1;
  /** Insert económico en la bitácora física existente. */
  private static final String INSERT_SQL = """
      insert into llm.ai_call_log
        (id, occurred_at, function_key, provider, model, domain, course_cohort_id, user_id,
         input_tokens, output_tokens, cost_usd, latency_ms, outcome, attempts, request_id, traceparent,
         economic_operation_id, gateway_operation_id, dispatch_deadline, attempt_sequence, deployment_id,
         attempt_state, usage_quality, cost_quality, credential_id, credential_scope,
         price_input_per_1k, price_output_per_1k, price_source, price_effective_from, course_ai_enabled,
         organization_id, routing_reason)
      values (:id, clock_timestamp(), :function, :provider, :model, :domain, :course, :user,
         null, null, null, 0, 'UNKNOWN', 1, :request, :trace, :logical, :operation, :deadline, :sequence, :deployment,
         'AUTHORIZED', 'UNKNOWN', 'UNKNOWN', :credential, cast(:scope as llm.provider_credential_scope),
         :priceIn, :priceOut, :priceSource, :priceFrom, :courseAi, %s, :routing)
      """.formatted(AiCallLogRepository.ORGANIZATION_OF_CALL.formatted(":course", ":credential", ":organization"));
  /** Acceso JDBC transaccional. */
  private final JdbcTemplate jdbc;
  /** Primitivas de auditoría y reloj. */
  private final EconomicSql sql;
  /** Lock y validación del claim. */
  private final EconomicOperations operations;

  EconomicAttempts(JdbcTemplate jdbcParam, EconomicSql sqlParam, EconomicOperations operationsParam) {
    this.jdbc = jdbcParam;
    this.sql = sqlParam;
    this.operations = operationsParam;
  }

  boolean authorize(EconomicClaim claim, Attempt attempt) {
    var operation = operations.lock(claim.operationId());
    requireFixed(operation);
    operations.requireClaim(operation, claim);
    var existing = find(attempt.id());
    if (existing.isPresent()) {
      if (!operation.id().equals(existing.get().operationId()) || !existing.get().sameAttempt(attempt)) {
        throw EconomicSql.failure(Reason.IDEMPOTENCY_CONFLICT);
      }
      return false;
    }
    operations.requireLive(operation, claim);
    if (operation.state() != ReservationState.HELD && operation.state() != ReservationState.EXPOSED) {
      throw EconomicSql.failure(Reason.OPERATION_CLOSED);
    }
    Integer active = jdbc.queryForObject("select count(*) from llm.ai_call_log"
        + " where economic_operation_id = ? and attempt_state = 'AUTHORIZED'", Integer.class, operation.id());
    if (active != null && active > 0) {
      throw EconomicSql.failure(Reason.ATTEMPT_IN_FLIGHT);
    }
    operations.requireDispatchCapacity(operation);
    var command = operation.command();
    var physical = new PhysicalAttemptPort.Operation(operation.id(), command.function(), command.attribution(), command.trace());
    // Sin organización a propósito: una operación lógica siempre tiene curso
    // (GatewayLogicalInvocation lo exige) y con curso la decide el trigger de V196.
    insert(new PhysicalAttemptPort.Request(physical, attempt, operation.expiresAt()), operation.id());
    jdbc.update("update llm.gateway_economic_operations set state = 'EXPOSED', updated_at = clock_timestamp() where id = ?",
        operation.id());
    sql.event(operation.id(), "DISPATCH_AUTHORIZED", claim.generation(), attempt.id().toString());
    return true;
  }

  void insert(PhysicalAttemptPort.Request request, UUID logicalId) {
    var command = request.operation();
    var attempt = request.attempt();
    var price = attempt.price();
    var params = new MapSqlParameterSource()
        .addValue("id", attempt.id()).addValue("function", command.function().name())
        .addValue("provider", attempt.target().provider()).addValue("model", attempt.target().model())
        .addValue("domain", command.attribution().domain().wire()).addValue("course", command.attribution().courseCohortId())
        .addValue("user", command.attribution().userId()).addValue("request", command.trace().requestId())
        .addValue("trace", command.trace().traceparent()).addValue("operation", command.id())
        .addValue("logical", logicalId).addValue("deadline", Timestamp.from(request.deadline()))
        .addValue("credential", attempt.target().credential() == null ? null : attempt.target().credential().id())
        .addValue("scope", attempt.target().credential() == null ? null : attempt.target().credential().scope())
        .addValue("sequence", attempt.ordinal()).addValue("deployment", attempt.target().deploymentId())
        .addValue("priceIn", price == null ? null : price.inputPerThousandUsd())
        .addValue("priceOut", price == null ? null : price.outputPerThousandUsd())
        .addValue("priceSource", price == null ? null : price.source())
        .addValue("priceFrom", price == null ? null : Timestamp.from(price.effectiveFrom()))
        .addValue("courseAi", attempt.courseAiEnabled())
        .addValue("organization", request.organizationId())
        // Igual que el escritor legado: manda la atribución explícita del llamador
        // (asistente) y, si no trae, el motivo del alcance que abrió la política.
        // La operación lógica no arma el Request con el motivo: viaja en el intento.
        .addValue("routing", routingReason(command.attribution().routingReason(), request.routingReason(),
            attempt.routingReason()));
    new NamedParameterJdbcTemplate(jdbc).update(INSERT_SQL, params);
  }

  private static String routingReason(String... candidates) {
    for (String candidate : candidates) {
      if (candidate != null) {
        return candidate;
      }
    }
    return null;
  }

  Optional<StoredPhysicalAttempt> find(UUID id) {
    return jdbc.query("select * from llm.ai_call_log where id = ? and attempt_state <> 'LEGACY'",
        StoredPhysicalAttempt::map, id).stream().findFirst();
  }

  void record(UUID id, PhysicalEvidence evidence) {
    var operation = lockOwner(id);
    var stored = find(id).orElseThrow(() -> EconomicSql.failure(Reason.MISSING_CONFIGURATION));
    var refined = stored.evidence().refine(evidence);
    if ("OBSERVED".equals(stored.state()) && stored.evidence().equals(refined)) {
      return;
    }
    var usage = refined.usage();
    var cost = refined.cost(stored.attempt().price());
    String costQuality = cost == null ? "UNKNOWN" : usage.quality() == TokenUsage.Quality.REPORTED ? "CALCULATED" : "ESTIMATED";
    jdbc.update("update llm.ai_call_log set attempt_state = 'OBSERVED', input_tokens = ?, output_tokens = ?, cost_usd = ?,"
        + " usage_quality = ?, cost_quality = ?, latency_ms = ?, outcome = ?, observed_at = clock_timestamp() where id = ?",
        usage.inputTokens(), usage.outputTokens(), cost, usage.quality().name(), costQuality,
        refined.latencyMs(), refined.outcome().name(), id);
    ResourceChangedSignals.aiCall(jdbc, stored.request().operation().attribution().courseCohortId());
    if (operation == null) {
      sql.physicalEvent(id, "PHYSICAL_" + refined.outcome().name());
    } else {
      sql.event(operation.id(), "PHYSICAL_" + refined.outcome().name(), operation.claim().generation(), id.toString());
    }
  }


  void reconcilePrice(PhysicalAttemptPort.PriceResolution resolution) {
    lockOwner(resolution.attemptId());
    var stored = find(resolution.attemptId()).orElseThrow(() -> EconomicSql.failure(Reason.MISSING_CONFIGURATION));
    var price = resolution.price();
    if (stored.attempt().price() != null) {
      String previousReference = jdbc.queryForObject("select price_resolution_reference from llm.ai_call_log where id = ?",
          String.class, resolution.attemptId());
      if (resolution.evidenceReference().equals(previousReference) && stored.hasPrice(price)) {
        return;
      }
      throw EconomicSql.failure(Reason.IDEMPOTENCY_CONFLICT);
    }
    var cost = stored.evidence().cost(price);
    String quality = cost == null ? "UNKNOWN"
        : stored.evidence().usage().quality() == TokenUsage.Quality.REPORTED ? "CALCULATED" : "ESTIMATED";
    int updated = jdbc.update("update llm.ai_call_log set price_input_per_1k = ?, price_output_per_1k = ?,"
        + " price_source = ?, price_effective_from = ?, price_resolution_reference = ?, cost_usd = ?, cost_quality = ?"
        + " where id = ? and price_source is null and ? <= occurred_at",
        price.inputPerThousandUsd(), price.outputPerThousandUsd(), price.source(), Timestamp.from(price.effectiveFrom()),
        resolution.evidenceReference(), cost, quality, resolution.attemptId(), Timestamp.from(price.effectiveFrom()));
    if (updated != EXPECTED_UPDATED_ROWS) {
      throw EconomicSql.failure(Reason.INVALID_EVIDENCE);
    }
    sql.physicalEvent(resolution.attemptId(), "PRICE_RESOLVED");
    ResourceChangedSignals.aiCall(jdbc, stored.request().operation().attribution().courseCohortId());
  }

  private StoredEconomicOperation lockOwner(UUID id) {
    var initial = find(id).orElseThrow(() -> EconomicSql.failure(Reason.MISSING_CONFIGURATION));
    if (initial.operationId() == null) {
      sql.lockPhysical(initial.request().operation().id());
      return null;
    }
    return operations.lock(initial.operationId());
  }

  void confirm(EconomicClaim claim, UUID winner) {
    var operation = operations.lock(claim.operationId());
    requireFixed(operation);
    operations.requireClaim(operation, claim);
    if (operation.state() == ReservationState.CONFIRMED && winner.equals(operation.winner())) {
      return;
    }
    operations.requireLive(operation, claim);
    if (operation.state() != ReservationState.EXPOSED) {
      throw EconomicSql.failure(Reason.OPERATION_CLOSED);
    }
    var attempt = find(winner).orElseThrow(() -> EconomicSql.failure(Reason.INVALID_EVIDENCE));
    if (!operation.id().equals(attempt.operationId()) || attempt.evidence().outcome() != PhysicalEvidence.Outcome.VALID) {
      throw EconomicSql.failure(Reason.INVALID_EVIDENCE);
    }
    operations.close(operation, ReservationState.CONFIRMED, "valid-response", winner);
  }

  private static void requireFixed(StoredEconomicOperation operation) {
    if (operation.command().terms().mode() != LogicalOperation.SettlementMode.FIXED) {
      throw EconomicSql.failure(Reason.INVALID_EVIDENCE);
    }
  }
}
