package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence;

import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyActivation;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyRecord;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyVersion;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityThresholds;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationPolicyPort;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Versiones de política y activaciones sobre JDBC (MOD-H10a). Las dos tablas
 * son append-only. La política activa es la última activación. */
@Repository
public class ModerationPolicyJdbcRepository implements ModerationPolicyPort {

  /** Clave del candado de escritura de las políticas. */
  private static final String LOCK_KEY = "llm:moderation-policy";
  /** Mapa de severidad por categoría. */
  private static final TypeReference<Map<String, ModerationSeverity>> SEVERITIES =
      new TypeReference<>() { };
  /** Mapa de categoría del corpus a categoría del proveedor. */
  private static final TypeReference<Map<String, String>> NAMES = new TypeReference<>() { };
  /** Umbrales por proveedor. */
  private static final TypeReference<Map<String, SeverityThresholds>> THRESHOLDS =
      new TypeReference<>() { };
  /** Severidad por categoría, por proveedor. */
  private static final TypeReference<Map<String, Map<String, ModerationSeverity>>> BY_PROVIDER =
      new TypeReference<>() { };

  /** Columnas de una versión, en el orden que lee {@link #toRecord}. */
  private static final String VERSION_COLUMNS = """
      v.version, v.policy_hash, v.corpus_policy::text as corpus_policy,
      v.provider_thresholds::text as provider_thresholds,
      v.provider_categories::text as provider_categories,
      v.category_map::text as category_map, v.golden_version, v.parent_version,
      v.reason, v.actor, v.created_at
      """;
  /** Columnas de una activación, en el orden que lee {@link #toActivation}. */
  private static final String ACTIVATION_COLUMNS = """
      seq, policy_version, previous_version, action, actor, reason, exception_reason,
      idempotency_key, created_at
      """;
  /** Lectura de versiones guardadas. */
  private static final String SELECT_VERSIONS =
      "select " + VERSION_COLUMNS + " from llm.moderation_policy_versions v ";
  /** Lectura de activaciones. */
  private static final String SELECT_ACTIVATIONS =
      "select " + ACTIVATION_COLUMNS + " from llm.moderation_policy_activations ";
  /** La última activación de cada organización. */
  private static final String SELECT_ACTIVE_BY_ORGANIZATION = "select a.organization_id as owner, " + VERSION_COLUMNS + """
      from (select distinct on (organization_id) organization_id, policy_version
              from llm.moderation_policy_activations order by organization_id, seq desc) a
      join llm.moderation_policy_versions v
        on v.organization_id = a.organization_id and v.version = a.policy_version
      """;
  /** Versión de la última activación. */
  private static final String SELECT_ACTIVE = "select " + VERSION_COLUMNS + """
      from llm.moderation_policy_activations a
      join llm.moderation_policy_versions v
        on v.organization_id = a.organization_id and v.version = a.policy_version
      where a.organization_id = ?
      order by a.seq desc limit 1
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
  public ModerationPolicyJdbcRepository(JdbcTemplate jdbcParam, ObjectMapper mapperParam,
      OrganizationScopeContext organizationsParam) {
    this.jdbc = jdbcParam;
    this.mapper = mapperParam;
    this.organizations = organizationsParam;
  }

  /** Toma el candado de escritura. No pensado para extensión.
   * @return el número de la próxima versión */
  @Override
  public int lockForWrite() {
    UUID organization = organizations.organizationForWrite();
    jdbc.queryForList("select pg_advisory_xact_lock(hashtext(?))", LOCK_KEY + ":" + organization);
    Integer last =
        jdbc.queryForObject(
            "select coalesce(max(version), 0) from llm.moderation_policy_versions"
                + " where organization_id = ?", Integer.class, organization);
    return (last == null ? 0 : last) + 1;
  }

  /** La política que rige. No pensado para extensión.
   * @return la versión de la última activación, si hay */
  @Override
  public Optional<Integer> activeVersion() {
    return jdbc
        .queryForList(
            "select policy_version from llm.moderation_policy_activations"
                + " where organization_id = ? order by seq desc limit 1",
            Integer.class, organizations.organizationFilter())
        .stream()
        .findFirst();
  }

  /** Lo que consulta el clasificador. No pensado para extensión.
   * @return la versión activa, o vacío si nunca se activó una */
  @Override
  public Optional<PolicyVersion> active() {
    return jdbc
        .query(SELECT_ACTIVE, (rs, row) -> toRecord(rs), organizations.organizationFilter())
        .stream()
        .findFirst()
        .map(PolicyRecord::policy);
  }

  /** Lo que recarga cada instancia. No pensado para extensión.
   * @return la versión activa de cada organización que activó una */
  @Override
  public Map<UUID, PolicyVersion> activeByOrganization() {
    Map<UUID, PolicyVersion> active = new HashMap<>();
    jdbc.query(SELECT_ACTIVE_BY_ORGANIZATION, rs -> {
      active.put(rs.getObject("owner", UUID.class), toRecord(rs).policy());
    });
    return active;
  }

  /** Guarda una versión. No pensado para extensión.
   * @param record versión nueva */
  @Override
  public void save(PolicyRecord record) {
    PolicyRecord.Corpus corpus = record.corpus();
    jdbc.update("""
        insert into llm.moderation_policy_versions (organization_id, version, policy_hash, corpus_policy,
          provider_thresholds, provider_categories, category_map, golden_version,
          parent_version, reason, actor)
        values (?, ?, ?, ?::jsonb, ?::jsonb, ?::jsonb, ?::jsonb, ?, ?, ?, ?)
        """, organizations.organizationForWrite(), record.version(), corpus.hash(), write(corpus.policy()),
        write(record.policy().thresholds()), write(record.policy().categories()),
        write(corpus.categoryMap()), corpus.goldenVersion(), record.origin().parentVersion(),
        record.origin().reason(), record.origin().actor());
  }

  /** Una versión. No pensado para extensión.
   * @param version número de versión
   * @return la versión guardada, si existe */
  @Override
  public Optional<PolicyRecord> find(int version) {
    return jdbc
        .query(SELECT_VERSIONS + "where v.organization_id = ? and v.version = ?", (rs, row) -> toRecord(rs),
            organizations.organizationFilter(), version)
        .stream()
        .findFirst();
  }

  /** Todas las versiones. No pensado para extensión.
   * @return de la más nueva a la más vieja */
  @Override
  public List<PolicyRecord> versions() {
    return jdbc.query(SELECT_VERSIONS + "where v.organization_id = ? order by v.version desc",
        (rs, row) -> toRecord(rs), organizations.organizationFilter());
  }

  /** Registra una activación. No pensado para extensión.
   * @param change versión que pasa a regir
   * @param provenance ADMIN y motivos
   * @param idempotencyKey clave del pedido, o {@code null}
   * @return la activación registrada */
  @Override
  public PolicyActivation activate(
      PolicyActivation.Change change,
      PolicyActivation.Provenance provenance,
      String idempotencyKey) {
    return jdbc.queryForObject("""
        insert into llm.moderation_policy_activations (organization_id, policy_version, previous_version,
          action, actor, reason, exception_reason, idempotency_key)
        values (?, ?, ?, ?, ?, ?, ?, ?)
        returning
        """ + ACTIVATION_COLUMNS, (rs, row) -> toActivation(rs),
        organizations.organizationForWrite(), change.policyVersion(), change.previousVersion(), change.action().name(),
        provenance.actor(), provenance.reason(), provenance.exceptionReason(), idempotencyKey);
  }

  /** Una activación ya hecha. No pensado para extensión.
   * @param idempotencyKey clave del pedido
   * @return la activación con esa clave, si hay */
  @Override
  public Optional<PolicyActivation> activationByKey(String idempotencyKey) {
    return jdbc
        .query(
            SELECT_ACTIVATIONS + "where organization_id = ? and idempotency_key = ?",
            (rs, row) -> toActivation(rs),
            organizations.organizationFilter(), idempotencyKey)
        .stream()
        .findFirst();
  }

  /** El registro de activaciones. No pensado para extensión.
   * @return de la más nueva a la más vieja */
  @Override
  public List<PolicyActivation> activations() {
    return jdbc.query(SELECT_ACTIVATIONS + "where organization_id = ? order by seq desc",
        (rs, row) -> toActivation(rs), organizations.organizationFilter());
  }

  private PolicyRecord toRecord(ResultSet rs) throws SQLException {
    int parent = rs.getInt("parent_version");
    Integer parentVersion = rs.wasNull() ? null : parent;
    return new PolicyRecord(
        new PolicyVersion(
            rs.getInt("version"),
            read(rs.getString("provider_thresholds"), THRESHOLDS),
            read(rs.getString("provider_categories"), BY_PROVIDER)),
        new PolicyRecord.Corpus(
            rs.getString("policy_hash").trim(),
            read(rs.getString("corpus_policy"), SEVERITIES),
            read(rs.getString("category_map"), NAMES),
            rs.getInt("golden_version")),
        new PolicyRecord.Origin(
            parentVersion, rs.getString("reason"), rs.getObject("actor", UUID.class)),
        rs.getTimestamp("created_at").toInstant());
  }

  private PolicyActivation toActivation(ResultSet rs) throws SQLException {
    int previous = rs.getInt("previous_version");
    Integer previousVersion = rs.wasNull() ? null : previous;
    return new PolicyActivation(
        rs.getLong("seq"),
        new PolicyActivation.Change(
            rs.getInt("policy_version"),
            previousVersion,
            PolicyActivation.Action.valueOf(rs.getString("action"))),
        new PolicyActivation.Provenance(
            rs.getObject("actor", UUID.class),
            rs.getString("reason"),
            rs.getString("exception_reason")),
        rs.getString("idempotency_key"),
        rs.getTimestamp("created_at").toInstant());
  }

  private String write(Object value) {
    try {
      return mapper.writeValueAsString(value);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Política ilegible", e);
    }
  }

  private <T> T read(String json, TypeReference<T> type) {
    try {
      return mapper.readValue(json, type);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Política ilegible", e);
    }
  }
}
