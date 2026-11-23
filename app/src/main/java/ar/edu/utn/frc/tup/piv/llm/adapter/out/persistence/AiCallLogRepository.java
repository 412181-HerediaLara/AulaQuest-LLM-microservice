package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.model.AiCallEntry;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationCallEntry;
import ar.edu.utn.frc.tup.piv.llm.application.model.AiDailyUsage;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiCallLogPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Registro persistente de llamadas de IA ({@code llm.ai_call_log}).
 * Solo metadatos, sin texto de pedidos ni respuestas. */
@Repository
public class AiCallLogRepository implements AiCallLogPort {
  /** Organización de una llamada, con curso, key y contexto como parámetros.
   * Sin curso es la de la key, que es quien paga (misma regla que {@code
   * ProviderCredentialPort.inRequestOrganization}) y, si no hay, la del
   * contexto. Con curso queda nula y decide el trigger de V196: un curso sin
   * dueño no se abre a la organización de la key. */
  public static final String ORGANIZATION_OF_CALL =
      "case when cast(%1$s as uuid) is null then coalesce("
          + "(select coalesce(c.organization_id, o.organization_id) from llm.provider_credentials c"
          + " left join llm.course_organizations o on o.course_id = c.course_cohort_id where c.id = %2$s),"
          + " cast(%3$s as uuid)) end";

  /** Inserta una llamada terminada. */
  private static final String INSERT_SQL =
      "insert into llm.ai_call_log (id, occurred_at, function_key, provider,"
          + " model, domain, course_cohort_id, user_id, course_ai_enabled,"
          + " input_tokens, output_tokens, cost_usd, latency_ms, outcome,"
          + " attempts, request_id, traceparent, credential_id, credential_scope, organization_id,"
          + " cached_tokens, routing_reason, notebook_credit_usage, student_key_turn)"
          + " values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?,"
          + " coalesce(cast(? as llm.provider_credential_scope),"
          + " (select scope from llm.provider_credentials where id = ?)), "
          + ORGANIZATION_OF_CALL.formatted("?", "?", "?") + ", ?, ?, ?, ?)";

  /** Solo las funciones de {@code ModelFunction}: cualquier otra function_key
   * (por ejemplo {@code CALIBRATION}) no tiene tope y no debe llegar a {@code
   * valueOf}. */
  private static final String MODEL_FUNCTIONS =
      Arrays.stream(ModelFunction.values())
          .map(function -> "'" + function.name() + "'")
          .collect(Collectors.joining(", "));

  /** Reconstruye topes de plataforma: conserva el hecho físico personal/local,
   * pero no lo incorpora al presupuesto del sistema. Sin atribución conocida no
   * se inventa una exención. Las filas de calibración no cuentan para topes. */
  private static final String USAGE_SINCE_SQL =
      "select l.organization_id, function_key, count(*) as calls,"
          + " coalesce(sum(cost_usd), 0) as cost_usd,"
          + " coalesce(sum(coalesce(input_tokens::bigint, 0) + coalesce(output_tokens, 0)), 0) as tokens"
          + " from llm.ai_call_log l where occurred_at >= ?"
          + " and function_key in (" + MODEL_FUNCTIONS + ")"
          + " and (outcome in ('OK','VALID') or cost_usd > 0)"
          + " and (credential_scope is null or credential_scope not in ('USER', 'STUDENT'))"
          + " and not exists (select 1 from llm.provider_credentials c"
          + " where c.id=l.credential_id and c.owner_user_id is not null)"
          + " and lower(btrim(provider)) <> 'onnx-local'"
          + " group by l.organization_id, function_key";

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
        call.credentialScope(),
        call.credentialId(),
        attribution.courseCohortId(),
        call.credentialId(),
        call.organizationId(),
        measure.cachedTokens(),
        attribution.routingReason() != null ? attribution.routingReason()
            : call.routingReason() == null ? null : call.routingReason().name(),
        attribution.notebookCreditUsage(),
        attribution.studentKeyTurn());
  }

  /** {@inheritDoc} */
  @Override
  public void saveCalibration(CalibrationCallEntry entry) {
    var attribution = entry.attribution();
    var measure = entry.measure();
    // Calibración: sin alumno (user_id nulo), sin key registrada en la fila y con
    // function_key fija. El orden de parámetros coincide con INSERT_SQL.
    jdbc.update(
        INSERT_SQL,
        UUID.randomUUID(),
        Timestamp.from(entry.occurredAt()),
        CalibrationCallEntry.FUNCTION_KEY,
        entry.provider(),
        entry.model(),
        attribution.domain().wire(),
        attribution.courseCohortId(),
        null,
        null,
        measure.inputTokens(),
        measure.outputTokens(),
        entry.costUsdOrZero(),
        measure.latencyMs(),
        measure.outcome(),
        measure.attempts(),
        entry.trace().requestId(),
        entry.trace().traceparent(),
        null,
        null,
        null,
        attribution.courseCohortId(),
        null,
        entry.organizationId(),
        null,
        attribution.routingReason(),
        false,
        false);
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
                rs.getBigDecimal("cost_usd"), rs.getLong("tokens"),
                rs.getObject("organization_id", UUID.class)),
        Timestamp.from(since));
  }
}
