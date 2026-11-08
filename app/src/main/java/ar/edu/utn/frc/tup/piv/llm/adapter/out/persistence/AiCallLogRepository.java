package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.model.AiCallEntry;
import ar.edu.utn.frc.tup.piv.llm.application.model.AiDailyUsage;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiCallLogPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Registro persistente de llamadas de IA ({@code llm.ai_call_log}).
 * Solo metadatos, sin texto de pedidos ni respuestas. */
@Repository
public class AiCallLogRepository implements AiCallLogPort {
  /** Inserta una llamada terminada. */
  private static final String INSERT_SQL =
      "insert into llm.ai_call_log (id, occurred_at, function_key, provider,"
          + " model, domain, course_cohort_id, user_id, course_ai_enabled,"
          + " input_tokens, output_tokens, cost_usd, latency_ms, outcome,"
          + " attempts, request_id, traceparent, credential_id, credential_scope)"
          + " values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?,"
          + " (select scope from llm.provider_credentials where id = ?))";

  /** Reconstruye topes de plataforma: conserva el hecho físico personal/local,
   * pero no lo incorpora al presupuesto del sistema. Sin atribución conocida
   * no se inventa una exención. */
  private static final String USAGE_SINCE_SQL =
      "select function_key, count(*) as calls,"
          + " coalesce(sum(cost_usd), 0) as cost_usd,"
          + " coalesce(sum(input_tokens::bigint + output_tokens), 0) as tokens"
          + " from llm.ai_call_log l where occurred_at >= ?"
          + " and (outcome in ('OK','VALID') or cost_usd > 0)"
          + " and credential_scope is distinct from 'USER'"
          + " and not exists (select 1 from llm.provider_credentials c"
          + " where c.id=l.credential_id and c.owner_user_id is not null)"
          + " and lower(btrim(provider)) <> 'onnx-local'"
          + " group by function_key";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam acceso JDBC */
  public AiCallLogRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** {@inheritDoc} */
  @Override
  public void save(AiCallEntry entry) {
    var call = entry.call();
    var attribution = entry.attribution();
    var measure = entry.measure();
    jdbc.update(
        INSERT_SQL,
        UUID.randomUUID(),
        Timestamp.from(entry.occurredAt()),
        call.function().name(),
        call.provider(),
        call.model(),
        attribution.domain().wire(),
        attribution.courseCohortId(),
        attribution.userId(),
        entry.courseAiEnabled(),
        measure.inputTokens(),
        measure.outputTokens(),
        measure.costUsd(),
        measure.latencyMs(),
        measure.outcome(),
        measure.attempts(),
        entry.trace().requestId(),
        entry.trace().traceparent(),
        call.credentialId(),
        call.credentialId());
  }

  /** {@inheritDoc} */
  @Override
  public List<AiDailyUsage> successfulUsageSince(Instant since) {
    return jdbc.query(
        USAGE_SINCE_SQL,
        (rs, row) ->
            new AiDailyUsage(
                ModelFunction.valueOf(rs.getString("function_key")),
                rs.getLong("calls"),
                rs.getBigDecimal("cost_usd"), rs.getLong("tokens")),
        Timestamp.from(since));
  }
}
