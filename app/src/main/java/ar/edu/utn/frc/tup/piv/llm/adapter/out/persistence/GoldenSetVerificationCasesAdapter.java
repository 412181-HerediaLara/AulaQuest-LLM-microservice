package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.GoldenSetVerificationCasesPort;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Lee y amplía el golden set en borrador de una calibración con los casos que
 * el docente resolvió. Solo escribe filas de {@code golden_set_cases} de una
 * versión en borrador: una publicada es inmutable. */
@Repository
public class GoldenSetVerificationCasesAdapter implements GoldenSetVerificationCasesPort {
  /** Clave de los metadatos que liga el caso con el intento de origen. */
  static final String ATTEMPT_KEY = "verification_attempt_id";
  /** Autor de los casos que vienen de la memoria del docente. */
  static final String AUTHOR = "verificacion-docente";
  /** Rúbrica con dimensiones definidas por el docente. */
  private static final String MODULAR_CUSTOM = "MODULAR_CUSTOM";

  /** Acceso JDBC. */
  private final JdbcTemplate jdbc;
  /** Serializador JSON. */
  private final ObjectMapper json;

  /** @param jdbcParam acceso JDBC
   * @param jsonParam serializador JSON */
  public GoldenSetVerificationCasesAdapter(JdbcTemplate jdbcParam, ObjectMapper jsonParam) {
    this.jdbc = jdbcParam;
    this.json = jsonParam;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<List<Existing>> existingIfDraft(UUID goldenSetVersionId) {
    Boolean draft = jdbc.queryForObject(
        "SELECT EXISTS (SELECT 1 FROM llm.golden_set_versions WHERE id = ? AND state = 'DRAFT')",
        Boolean.class, goldenSetVersionId);
    if (!Boolean.TRUE.equals(draft)) {
      return Optional.empty();
    }
    return Optional.of(cases(goldenSetVersionId));
  }

  /** {@inheritDoc} */
  @Override
  public List<Existing> cases(UUID goldenSetVersionId) {
    return jdbc.query(
        "SELECT reference_scores::text AS scores, safe_metadata ->> '" + ATTEMPT_KEY + "' AS attempt"
            + " FROM llm.golden_set_cases WHERE golden_set_version_id = ? ORDER BY case_order",
        (rs, row) -> new Existing(scores(rs.getString("scores")),
            rs.getString("attempt") == null ? null : UUID.fromString(rs.getString("attempt"))),
        goldenSetVersionId);
  }

  /** {@inheritDoc} */
  @Override
  public List<RubricDimension> dimensions(UUID rubricVersionId) {
    String kind = jdbc.query("SELECT rubric_kind FROM llm.rubric_version_v2 WHERE id = ?",
        (rs, row) -> rs.getString("rubric_kind"), rubricVersionId).stream().findFirst().orElse(null);
    String table = MODULAR_CUSTOM.equalsIgnoreCase(kind) ? "rubric_custom_dimensions" : "rubric_dimension_v2";
    return jdbc.query("SELECT dimension_key, anchors::text AS anchors FROM llm." + table
        + " WHERE rubric_version_id = ? ORDER BY dimension_key",
        (rs, row) -> new RubricDimension(rs.getString("dimension_key"),
            AnchorScores.of(json, rs.getString("anchors"))), rubricVersionId);
  }

  /** {@inheritDoc} */
  @Override
  public void append(UUID goldenSetVersionId, JsonNode transcript, Map<String, Integer> scores, UUID attemptId) {
    ObjectNode metadata = json.createObjectNode().put(ATTEMPT_KEY, attemptId.toString());
    jdbc.update("INSERT INTO llm.golden_set_cases (golden_set_version_id, case_order, review_state, transcript,"
        + " challenge_context, safe_metadata, author, reference_scores)"
        + " VALUES (?, COALESCE((SELECT max(case_order) + 1 FROM llm.golden_set_cases"
        + " WHERE golden_set_version_id = ?), 0), 'REVIEWED', ?::jsonb, '{}'::jsonb, ?::jsonb, ?, ?::jsonb)",
        goldenSetVersionId, goldenSetVersionId, text(transcript), text(metadata), AUTHOR, text(scores));
  }

  private String text(Object value) {
    try {
      return json.writeValueAsString(value);
    } catch (JsonProcessingException failure) {
      throw new IllegalStateException("Cannot serialize a verification case", failure);
    }
  }

  private Map<String, Integer> scores(String text) {
    try {
      Map<String, Integer> out = new LinkedHashMap<>();
      json.readTree(text).fields().forEachRemaining(field -> out.put(field.getKey(), field.getValue().asInt()));
      return out;
    } catch (JsonProcessingException failure) {
      throw new IllegalStateException("Invalid reference scores", failure);
    }
  }
}
