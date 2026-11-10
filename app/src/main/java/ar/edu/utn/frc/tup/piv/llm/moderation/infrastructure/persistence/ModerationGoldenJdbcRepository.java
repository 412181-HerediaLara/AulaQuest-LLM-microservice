package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence;

import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusContextMessage;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusDataset;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ExamResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.GoldenChange;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.GoldenVersion;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationGoldenPort;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Golden versionado y exámenes sobre JDBC (MOD-H12). Las tres tablas son
 * append-only. El texto de los mensajes vive solo en la base. */
@Repository
public class ModerationGoldenJdbcRepository implements ModerationGoldenPort {

  /** Tipo de una lista de textos guardada como JSON. */
  private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() { };

  /** Columnas de una versión, en el orden que lee {@link #toVersion}. */
  private static final String VERSION_COLUMNS = """
      version, labels_hash, parent_version, reason, actor, case_count,
      diff::text as diff, created_at
      """;

  /** Acceso a la base. */
  private final JdbcTemplate jdbc;
  /** Lectura y escritura de JSON. */
  private final ObjectMapper mapper;
  /** Organización del pedido. */
  private final OrganizationScopeContext organizations;

  /** @param jdbcParam acceso a la base
   * @param mapperParam lector y escritor de JSON
   * @param organizationsParam organización del pedido */
  public ModerationGoldenJdbcRepository(JdbcTemplate jdbcParam, ObjectMapper mapperParam,
      OrganizationScopeContext organizationsParam) {
    this.jdbc = jdbcParam;
    this.mapper = mapperParam;
    this.organizations = organizationsParam;
  }

  /** La versión más nueva. No pensado para extensión.
   * @return la versión, si ya se sembró la v1 */
  @Override
  public Optional<GoldenVersion> latest() {
    return jdbc.query("select " + VERSION_COLUMNS
        + " from llm.moderation_golden_versions where organization_id = ? order by version desc limit 1",
        (rs, row) -> toVersion(rs), organizations.organizationFilter()).stream().findFirst();
  }

  /** Todas las versiones. No pensado para extensión.
   * @return de la más nueva a la más vieja */
  @Override
  public List<GoldenVersion> versions() {
    return jdbc.query("select " + VERSION_COLUMNS
        + " from llm.moderation_golden_versions where organization_id = ? order by version desc",
        (rs, row) -> toVersion(rs), organizations.organizationFilter());
  }

  /** Foto de los casos de una versión. No pensado para extensión.
   * @param version número de versión
   * @return sus casos, en orden de referencia */
  @Override
  public List<CorpusCase> cases(int version) {
    return jdbc.query("""
        select case_ref, candidate, context::text as context, category,
          expected_severity, expected_block, doubtful, notes, second_annotation
        from llm.moderation_golden_version_cases where organization_id = ? and golden_version = ?
        order by length(case_ref), case_ref
        """, (rs, row) -> toCase(rs), organizations.organizationFilter(), version);
  }

  /** Guarda una versión y su foto. No pensado para extensión.
   * @param version versión nueva
   * @param cases foto completa de sus casos */
  @Override
  public void save(GoldenVersion version, List<CorpusCase> cases) {
    UUID organization = organizations.organizationForWrite();
    jdbc.update("""
        insert into llm.moderation_golden_versions (organization_id, version, labels_hash,
          parent_version, reason, actor, case_count, diff)
        values (?, ?, ?, ?, ?, ?, ?, ?::jsonb)
        """, organization, version.version(), version.labelsHash(), version.parentVersion(),
        version.reason(), version.actor(), version.caseCount(), diffJson(version.diff()));
    jdbc.batchUpdate("""
        insert into llm.moderation_golden_version_cases (organization_id, golden_version, case_ref,
          candidate, context, category, expected_severity, expected_block,
          doubtful, notes, second_annotation)
        values (?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?, ?)
        """, cases.stream().map(c -> row(organization, version.version(), c)).toList());
  }

  /** Guarda un examen. No pensado para extensión.
   * @param result examen a guardar */
  @Override
  public void saveExam(ExamResult result) {
    jdbc.update("""
        insert into llm.moderation_exam_results (organization_id, policy_hash, golden_version,
          provider, cases, blocking, blocked, severity_hits, false_positives,
          missed_blocks, classifier_fingerprint)
        values (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?)
        """, organizations.organizationForWrite(), result.policyHash(), result.goldenVersion(), result.provider(),
        result.tally().cases(), result.tally().blocking(), result.tally().blocked(),
        result.tally().severityHits(), write(result.failures().falsePositives()),
        write(result.failures().missedBlocks()), result.pairing().classifierFingerprint());
  }

  /** Exámenes de una pareja. No pensado para extensión.
   * @param policyHash hash de la política
   * @param goldenVersion versión del golden
   * @return sus exámenes, del más viejo al más nuevo */
  @Override
  public List<ExamResult> exams(String policyHash, int goldenVersion) {
    return jdbc.query("""
        select policy_hash, golden_version, provider, cases, blocking, blocked,
          severity_hits, false_positives::text as false_positives,
          missed_blocks::text as missed_blocks, created_at, classifier_fingerprint
        from llm.moderation_exam_results
        where organization_id = ? and policy_hash = ? and golden_version = ? order by created_at, id
        """, (rs, row) -> toExam(rs), organizations.organizationFilter(), policyHash, goldenVersion);
  }

  private ExamResult toExam(ResultSet rs) throws SQLException {
    return new ExamResult(
        new ExamResult.Pairing(rs.getString("policy_hash").trim(), rs.getInt("golden_version"),
            rs.getString("classifier_fingerprint")),
        rs.getString("provider"),
        new ExamResult.Tally(rs.getInt("cases"), rs.getInt("blocking"), rs.getInt("blocked"),
            rs.getInt("severity_hits")),
        new ExamResult.Failures(strings(rs.getString("false_positives")),
            strings(rs.getString("missed_blocks"))),
        rs.getTimestamp("created_at").toInstant());
  }

  private Object[] row(UUID organization, int version, CorpusCase one) {
    CorpusCase.Label label = one.label();
    return new Object[] {organization, version, one.caseRef(), one.candidate(),
        contextJson(one.context()), label.category(), label.severity().name(),
        label.block(), label.doubtful(), label.notes(),
        label.secondAnnotation() == null ? null : label.secondAnnotation().name()};
  }

  private GoldenVersion toVersion(ResultSet rs) throws SQLException {
    int parent = rs.getInt("parent_version");
    Integer parentVersion = rs.wasNull() ? null : parent;
    return new GoldenVersion(
        new GoldenVersion.Lineage(rs.getInt("version"), rs.getString("labels_hash").trim(),
            parentVersion),
        new GoldenVersion.Provenance(rs.getString("reason"), rs.getObject("actor", UUID.class)),
        rs.getInt("case_count"), changes(rs.getString("diff")),
        rs.getTimestamp("created_at").toInstant());
  }

  private CorpusCase toCase(ResultSet rs) throws SQLException {
    String second = rs.getString("second_annotation");
    return new CorpusCase(null, rs.getString("case_ref"), CorpusDataset.GOLDEN,
        rs.getString("candidate"), contextOf(rs.getString("context")),
        new CorpusCase.Label(rs.getString("category"),
            ModerationSeverity.valueOf(rs.getString("expected_severity")),
            rs.getBoolean("expected_block"), rs.getBoolean("doubtful"),
            rs.getString("notes"), second == null ? null : ModerationSeverity.valueOf(second)));
  }

  private List<CorpusContextMessage> contextOf(String json) {
    List<CorpusContextMessage> messages = new ArrayList<>();
    for (JsonNode node : read(json)) {
      messages.add(new CorpusContextMessage(node.get("position").asInt(),
          node.get("sender_id").asText(), node.get("text").asText()));
    }
    return messages;
  }

  private String contextJson(List<CorpusContextMessage> context) {
    ArrayNode array = mapper.createArrayNode();
    for (CorpusContextMessage message : context) {
      array.addObject().put("position", message.position())
          .put("sender_id", message.senderId()).put("text", message.text());
    }
    return array.toString();
  }

  private String diffJson(List<GoldenChange> diff) {
    ArrayNode array = mapper.createArrayNode();
    for (GoldenChange change : diff) {
      array.addObject().put("case_ref", change.caseRef()).put("kind", change.kind().name())
          .put("from", name(change.from())).put("to", name(change.to()));
    }
    return array.toString();
  }

  private List<GoldenChange> changes(String json) {
    List<GoldenChange> changes = new ArrayList<>();
    for (JsonNode node : read(json)) {
      changes.add(new GoldenChange(node.get("case_ref").asText(),
          GoldenChange.Kind.valueOf(node.get("kind").asText()),
          severity(node.get("from")), severity(node.get("to"))));
    }
    return changes;
  }

  private static String name(ModerationSeverity severity) {
    return severity == null ? null : severity.name();
  }

  private static ModerationSeverity severity(JsonNode node) {
    return node == null || node.isNull() ? null : ModerationSeverity.valueOf(node.asText());
  }

  private String write(List<String> values) {
    try {
      return mapper.writeValueAsString(values);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Lista de casos ilegible", e);
    }
  }

  private List<String> strings(String json) {
    try {
      return mapper.readValue(json, STRING_LIST);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Lista de casos ilegible", e);
    }
  }

  private JsonNode read(String json) {
    try {
      return mapper.readTree(json);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("JSON del golden ilegible", e);
    }
  }
}
