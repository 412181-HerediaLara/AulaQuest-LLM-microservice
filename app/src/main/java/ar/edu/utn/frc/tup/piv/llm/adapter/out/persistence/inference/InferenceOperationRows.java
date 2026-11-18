package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.inference;

import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceCost;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceKey;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation.Detail;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation.FailureReason;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation.Message;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation.Payload;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation.WaitReason;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceTimeline;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.ModelRun;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.SchemaViolation;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Traduce filas de {@code inference_operations} al dominio y de vuelta. El
 * pedido se guarda como JSON (mensajes, esquema y cotas) solo mientras la
 * operación está viva. */
final class InferenceOperationRows {
  /** Lector y escritor JSON. */
  private final ObjectMapper mapper;

  /** @param mapperParam lector JSON */
  InferenceOperationRows(ObjectMapper mapperParam) {
    this.mapper = mapperParam;
  }

  /** @param rs fila
   * @return la operación
   * @throws SQLException si la fila no se puede leer */
  InferenceOperation operation(ResultSet rs) throws SQLException {
    var status = InferenceStatus.valueOf(rs.getString("status"));
    var key = new InferenceKey(rs.getString("caller_service"), rs.getObject("course_cohort_id", UUID.class),
        rs.getObject("inference_id", UUID.class));
    var payload = payload(rs.getString("request_payload"), rs.getBigDecimal("estimated_usd"));
    var detail = new Detail(enumOf(WaitReason.class, rs.getString("waiting_reason")),
        enumOf(FailureReason.class, rs.getString("failure_reason")), rs.getString("output_raw_text"),
        violations(rs.getString("output_schema_errors")), run(rs), rs.getString("failure_detail"),
        instant(rs, "ai_hold_until"));
    return new InferenceOperation(key, rs.getString("request_sha256"), status, payload, detail, cost(rs));
  }

  /** @param rs fila
   * @return las fechas de la operación
   * @throws SQLException si la fila no se puede leer */
  static InferenceTimeline timeline(ResultSet rs) throws SQLException {
    return new InferenceTimeline(instant(rs, "created_at"), instant(rs, "dispatched_at"),
        instant(rs, "completed_at"), instant(rs, "output_purged_at"));
  }

  /** @param payload pedido, o {@code null} si la operación terminó
   * @return JSON del pedido, o {@code null} */
  String payloadJson(Payload payload) {
    if (payload == null) {
      return null;
    }
    var node = mapper.createObjectNode();
    var messages = node.putArray("messages");
    payload.messages().forEach(m -> messages.addObject().put("role", m.role()).put("content", m.content()));
    node.put("output_schema", payload.outputSchema());
    node.put("max_output_tokens", payload.maxOutputTokens());
    node.put("timeout_ms", payload.timeoutMs());
    node.put("external_reference", payload.externalReference());
    return node.toString();
  }

  /** @param violations errores por ruta
   * @return JSON de los errores, o {@code null} si no hay */
  String violationsJson(List<SchemaViolation> violations) {
    if (violations.isEmpty()) {
      return null;
    }
    var array = mapper.createArrayNode();
    violations.forEach(v -> array.addObject().put("path", v.pointer()).put("message", v.message()));
    return array.toString();
  }

  private Payload payload(String json, BigDecimal estimatedUsd) {
    if (json == null) {
      return null;
    }
    JsonNode node = read(json);
    List<Message> messages = new ArrayList<>();
    node.path("messages").forEach(m -> messages.add(new Message(m.path("role").asText(), m.path("content").asText())));
    return new Payload(messages, node.path("output_schema").asText(),
        node.hasNonNull("max_output_tokens") ? node.get("max_output_tokens").asInt() : null,
        node.hasNonNull("timeout_ms") ? node.get("timeout_ms").asLong() : null, estimatedUsd,
        node.hasNonNull("external_reference") ? node.get("external_reference").asText() : null);
  }

  private List<SchemaViolation> violations(String json) {
    if (json == null) {
      return List.of();
    }
    List<SchemaViolation> violations = new ArrayList<>();
    read(json).forEach(v -> violations.add(new SchemaViolation(v.path("path").asText(), v.path("message").asText())));
    return violations;
  }

  private static ModelRun run(ResultSet rs) throws SQLException {
    var modelId = rs.getString("model_id");
    var model = modelId == null ? null
        : new ModelRun.Model(rs.getString("model_provider"), modelId, rs.getString("model_configuration_version"));
    var input = rs.getObject("usage_input_tokens", Integer.class);
    var output = rs.getObject("usage_output_tokens", Integer.class);
    var usage = input == null || output == null ? null
        : new ModelRun.Usage(input, output, "PROVIDER_REPORTED".equals(rs.getString("usage_measurement")));
    var finish = enumOf(ModelRun.FinishReason.class, rs.getString("finish_reason"));
    var credential = credential(rs);
    return model == null && usage == null && finish == null && credential == null ? null
        : new ModelRun(model, usage, finish, credential);
  }

  private static ModelRun.Credential credential(ResultSet rs) throws SQLException {
    var scope = enumOf(ModelRun.Scope.class, rs.getString("credential_scope"));
    return scope == null ? null
        : new ModelRun.Credential(scope, enumOf(ModelRun.FallbackReason.class, rs.getString("fallback_reason")));
  }

  private static InferenceCost cost(ResultSet rs) throws SQLException {
    return new InferenceCost(InferenceCost.State.valueOf(rs.getString("cost_state")), rs.getBigDecimal("cost_usd"),
        enumOf(InferenceCost.Measurement.class, rs.getString("cost_measurement")));
  }

  private JsonNode read(String json) {
    try {
      return mapper.readTree(json);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("A stored inference column is not valid JSON", e);
    }
  }

  private static Instant instant(ResultSet rs, String column) throws SQLException {
    Timestamp value = rs.getTimestamp(column);
    return value == null ? null : value.toInstant();
  }

  private static <E extends Enum<E>> E enumOf(Class<E> type, String value) {
    return value == null ? null : Enum.valueOf(type, value);
  }
}
