package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.ByokProviderId;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.RetentionClass;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Marcas BYOK por modelo del sistema, por organización. */
@Repository
public class ByokModelRepository implements ByokModelPort {
  /** Proveedor del catálogo de Codex. */
  private static final String CODEX = ByokProviderId.CHATGPT_CODEX;
  /** URL de OpenAI cuando el despliegue solo nombra el host. */
  private static final String OPENAI_BASE_URL = "https://" + RetentionClass.OPENAI_HOST + "/v1";
  /** Estado SQL de una violación de clave foránea. */
  private static final String FOREIGN_KEY_VIOLATION = "23503";
  /** Columna del despliegue. */
  private static final String DEPLOYMENT_ID = "deployment_id";
  /** Despliegues activos de chat de las keys de la organización, de cualquier
   * adaptador que el servicio sabe invocar, y los del catálogo propio de Codex
   * (sin credencial del sistema: la llamada usa la del alumno). El proveedor
   * público se deriva en Java ({@link ByokProviderId}) del adaptador y de la
   * URL del despliegue. */
  private static final String DEPLOYMENTS_BASE =
      "select coalesce(c.provider_key,d.provider_key) provider_key,"
          + "coalesce(c.public_configuration->>'baseUrl',p.base_url) base_url,d.id deployment_id,d.model_id,"
          + "coalesce(b.tutor_enabled,false) tutor_enabled,coalesce(b.code_agent_enabled,false) code_agent_enabled,"
          + "b.retention_class,coalesce(b.accepted_for_assisted_levels,false) accepted,b.accepted_by,b.accepted_at,"
          + "coalesce(b.probe_mode,'MODELS') probe_mode from llm.model_deployments d"
          + " left join llm.provider_credentials c on c.id=d.credential_id"
          + " left join llm.byok_provider p on p.id=d.byok_provider_id and p.removed_at is null"
          + " left join llm.byok_enabled_model b on b.deployment_id=d.id and b.organization_id=?"
          + " where d.state='ENABLED' and d.candidate_archived_at is null"
          + " and coalesce(d.capabilities->>'kind','chat')='chat'"
          + " and ((d.credential_id is not null and c.state='ACTIVE'"
          + "   and c.scope in ('GLOBAL','COURSE') and c.organization_id=?"
          + "   and c.provider_key in ('openai-compatible','gemini','anthropic'))"
          + "  or (d.provider_key='chatgpt-codex' and d.credential_id is null and d.organization_id=?)"
          // Catálogo vigente; los de curso solo con su curso.
          + "  or (p.id is not null and d.organization_id=?"
          + "   and (d.byok_course_cohort_id is null or d.byok_course_cohort_id=?::uuid)))";

  /** Fila de catálogo sin credencial; parámetros: Codex y organización. */
  private static final String CATALOG_ROW =
      "credential_id is null and (provider_key=? or byok_provider_id is not null) and organization_id=?";

  /** Despliegues cargados por un curso. */
  private static final String COURSE_DEPLOYMENTS =
      "select id from llm.model_deployments where byok_course_cohort_id is not null";

  /** Consulta del catálogo con sus marcas, ordenada. */
  private static final String DEPLOYMENTS_SQL = DEPLOYMENTS_BASE + " order by 1,2,d.model_id,d.id";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam plantilla JDBC */
  public ByokModelRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** {@inheritDoc} */
  @Override
  public List<ByokModel> list(UUID organizationId) {
    return jdbc.query(DEPLOYMENTS_SQL, (rs, row) -> model(rs), args(organizationId, null)).stream()
        .filter(Objects::nonNull).toList();
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public void replace(UUID organizationId, List<Mark> marks, UUID actor, Instant at) {
    Map<UUID, Acceptance> previous = new HashMap<>();
    jdbc.query("select deployment_id,accepted_for_assisted_levels,accepted_by,accepted_at"
        + " from llm.byok_enabled_model where organization_id=? and accepted_for_assisted_levels"
        + " and deployment_id not in (" + COURSE_DEPLOYMENTS + ")",
        rs -> {
          previous.put(rs.getObject(DEPLOYMENT_ID, UUID.class), new Acceptance(rs.getObject("accepted_by", UUID.class),
              rs.getTimestamp("accepted_at").toInstant()));
        }, organizationId);
    // Las marcas de los modelos de curso las maneja el curso, no esta pantalla.
    jdbc.update("delete from llm.byok_enabled_model where organization_id=? and deployment_id not in ("
        + COURSE_DEPLOYMENTS + ")", organizationId);
    for (Mark mark : marks) {
      if (mark.tutorEnabled() || mark.codeAgentEnabled()) {
        insert(organizationId, mark, actor, at, previous.get(mark.deploymentId()));
      }
    }
  }

  /** {@inheritDoc} */
  @Override
  public Set<UUID> existing(UUID organizationId, Set<UUID> deploymentIds) {
    return list(organizationId).stream().map(ByokModel::deploymentId).filter(deploymentIds::contains)
        .collect(Collectors.toSet());
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public ByokModel addCatalogModel(UUID organizationId, String modelId) {
    UUID deploymentId = jdbc.queryForObject(
        "insert into llm.model_deployments(id,provider_key,model_id,model_version,state,capabilities,"
            + "organization_id) values(gen_random_uuid(),?,?,?,'ENABLED',cast('{\"kind\":\"chat\"}' as jsonb),?)"
            + " returning id",
        UUID.class, CODEX, modelId, modelId, organizationId);
    return new ByokModel(deploymentId, CODEX, modelId, modelId, false, false,
        new Origin(CODEX, null, ByokProviderId.label(CODEX, null)),
        Policy.defaults(RetentionClass.defaultFor(CODEX, null)));
  }

  /** {@inheritDoc} */
  @Override
  public Optional<ByokModel> catalogModel(UUID organizationId, UUID deploymentId) {
    return jdbc.query(DEPLOYMENTS_BASE + " and d.id=? and (d.provider_key=? or d.byok_provider_id is not null)",
        (rs, row) -> model(rs), withArgs(args(organizationId, null), deploymentId, CODEX)).stream()
        .filter(Objects::nonNull).findFirst();
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public ByokModel addProviderModel(UUID organizationId, UUID byokProviderId, UUID courseOrNull, String modelId) {
    UUID deploymentId = jdbc.queryForObject(
        "insert into llm.model_deployments(id,provider_key,model_id,model_version,state,capabilities,"
            + "organization_id,byok_provider_id,byok_course_cohort_id) values(gen_random_uuid(),?,?,?,'ENABLED',"
            + "cast('{\"kind\":\"chat\"}' as jsonb),?,?,?) returning id",
        UUID.class, ByokProviderId.OPENAI_COMPATIBLE, modelId, modelId, organizationId, byokProviderId, courseOrNull);
    return jdbc.query(DEPLOYMENTS_BASE + " and d.id=?", (rs, row) -> model(rs),
        withArgs(args(organizationId, courseOrNull), deploymentId)).stream().filter(Objects::nonNull).findFirst()
        .orElseThrow(() -> new IllegalStateException("El proveedor del catálogo ya no está vigente"));
  }

  /** {@inheritDoc} */
  @Override
  public List<ByokModel> listCourse(UUID organizationId, UUID courseId) {
    return jdbc.query(DEPLOYMENTS_BASE + " and d.byok_course_cohort_id=? order by 1,2,d.model_id,d.id",
        (rs, row) -> model(rs), withArgs(args(organizationId, courseId), courseId)).stream()
        .filter(Objects::nonNull).toList();
  }

  /** {@inheritDoc} */
  @Override
  public void markCatalogModel(UUID organizationId, UUID deploymentId, RetentionClass retention, boolean accepted,
      UUID actor, Instant at) {
    insert(organizationId, new Mark(deploymentId, false, true, retention, accepted, PROBE_MODELS), actor, at, null);
  }

  /** {@inheritDoc} */
  @Override
  public boolean providerModelExists(UUID organizationId, UUID byokProviderId, UUID courseOrNull, String modelId) {
    return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from llm.model_deployments"
        + " where organization_id=? and byok_provider_id=? and byok_course_cohort_id is not distinct from ?::uuid"
        + " and model_id=? and state='ENABLED')", Boolean.class, organizationId, byokProviderId, courseOrNull,
        modelId));
  }

  /** {@inheritDoc} */
  @Override
  public int countCatalogModels(UUID organizationId, UUID courseOrNull) {
    Integer found = jdbc.queryForObject("select count(*) from llm.model_deployments where organization_id=?"
        + " and byok_provider_id is not null and byok_course_cohort_id is not distinct from ?::uuid"
        + " and state='ENABLED'", Integer.class, organizationId, courseOrNull);
    return found == null ? 0 : found;
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public int removeProviderModels(UUID organizationId, UUID byokProviderId) {
    int removed = 0;
    for (UUID id : jdbc.queryForList("select id from llm.model_deployments where organization_id=?"
        + " and byok_provider_id=? and state='ENABLED'", UUID.class, organizationId, byokProviderId)) {
      removed += removeCatalogModel(organizationId, id) ? 1 : 0;
    }
    return removed;
  }

  /** {@inheritDoc} */
  @Override
  public boolean isProviderCatalogModel(UUID organizationId, UUID deploymentId) {
    return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from llm.model_deployments"
        + " where organization_id=? and id=? and credential_id is null and byok_provider_id is not null)",
        Boolean.class, organizationId, deploymentId));
  }
  /** {@inheritDoc} */
  @Override
  public boolean catalogModelExists(UUID organizationId, String modelId) {
    Integer found = jdbc.queryForObject(
        "select count(*) from llm.model_deployments where provider_key=? and credential_id is null"
            + " and organization_id=? and model_id=? and state='ENABLED'",
        Integer.class, CODEX, organizationId, modelId);
    return found != null && found > 0;
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public boolean removeCatalogModel(UUID organizationId, UUID deploymentId) {
    Boolean deleted = jdbc.execute((ConnectionCallback<Boolean>) connection -> deleteUnreferenced(connection,
        organizationId, deploymentId));
    if (deleted != null) {
      return deleted;
    }
    // Referenciada por otra tabla: sale del catálogo con una baja lógica.
    return jdbc.update("update llm.model_deployments set state='DISABLED' where id=? and " + CATALOG_ROW,
        deploymentId, CODEX, organizationId) > 0;
  }

  /** Borra dentro de un savepoint, para no abortar la transacción.
   * @param connection conexión de la transacción
   * @param organizationId organización del catálogo
   * @param deploymentId despliegue a borrar
   * @return si se borró; {@code null} si está referenciado
   * @throws SQLException si falla por otro motivo */
  private static Boolean deleteUnreferenced(Connection connection, UUID organizationId, UUID deploymentId)
      throws SQLException {
    Savepoint attempt = connection.setSavepoint();
    Object[] args = {deploymentId, CODEX, organizationId};
    try (PreparedStatement delete = connection.prepareStatement("delete from llm.model_deployments where id=?"
        + " and " + CATALOG_ROW)) {
      for (int i = 0; i < args.length; i++) {
        delete.setObject(i + 1, args[i]);
      }
      return delete.executeUpdate() > 0;
    } catch (SQLException failure) {
      if (!FOREIGN_KEY_VIOLATION.equals(failure.getSQLState())) {
        throw failure;
      }
      connection.rollback(attempt);
      return null;
    }
  }

  // Parámetros de DEPLOYMENTS_BASE: marcas, credencial, Codex, catálogo, curso.
  private static Object[] args(UUID organizationId, UUID courseOrNull) {
    return new Object[] {organizationId, organizationId, organizationId, organizationId, courseOrNull};
  }

  private static Object[] withArgs(Object[] base, Object... more) {
    Object[] all = java.util.Arrays.copyOf(base, base.length + more.length);
    System.arraycopy(more, 0, all, base.length, more.length);
    return all;
  }

  private void insert(UUID organizationId, Mark mark, UUID actor, Instant at, Acceptance previous) {
    boolean accepted = Boolean.TRUE.equals(mark.acceptedForAssistedLevels());
    Acceptance acceptance = !accepted ? null : previous != null ? previous : new Acceptance(actor, at);
    jdbc.update("insert into llm.byok_enabled_model(organization_id,deployment_id,tutor_enabled,"
        + "code_agent_enabled,updated_by,updated_at,retention_class,accepted_for_assisted_levels,accepted_by,"
        + "accepted_at,probe_mode) values(?,?,?,?,?,?,?,?,?,?,?)", organizationId, mark.deploymentId(),
        mark.tutorEnabled(), mark.codeAgentEnabled(), actor, Timestamp.from(at), mark.retentionClass().name(),
        accepted, acceptance == null ? null : acceptance.by(),
        acceptance == null ? null : Timestamp.from(acceptance.at()), mark.probeMode());
  }

  private static ByokModel model(ResultSet rs) throws SQLException {
    String providerKey = rs.getString("provider_key");
    String baseUrl = baseUrlOf(providerKey, rs.getString("base_url"));
    String provider = ByokProviderId.of(providerKey, baseUrl);
    if (provider == null) {
      return null;
    }
    String model = rs.getString("model_id");
    RetentionClass stored = RetentionClass.parse(rs.getString("retention_class"));
    RetentionClass retention = stored != null ? stored : RetentionClass.defaultFor(providerKey, baseUrl);
    Timestamp acceptedAt = rs.getTimestamp("accepted_at");
    return new ByokModel(rs.getObject(DEPLOYMENT_ID, UUID.class), provider, model, model,
        rs.getBoolean("tutor_enabled"), rs.getBoolean("code_agent_enabled"),
        new Origin(providerKey, baseUrl, ByokProviderId.label(providerKey, baseUrl)),
        new Policy(retention, rs.getBoolean("accepted"), rs.getObject("accepted_by", UUID.class),
            acceptedAt == null ? null : acceptedAt.toInstant(), rs.getString("probe_mode")));
  }

  // La URL con la que se guarda la key del alumno: la del despliegue sin barra
  // final; si solo nombra el host de OpenAI, la de su API (/v1), como antes.
  // Gemini y Anthropic no tienen URL configurable.
  private static String baseUrlOf(String providerKey, String configured) {
    if (!ByokProviderId.OPENAI_COMPATIBLE.equals(providerKey) || configured == null || configured.isBlank()) {
      return null;
    }
    String trimmed = configured.trim().replaceFirst("/+$", "");
    return ("https://" + RetentionClass.OPENAI_HOST).equalsIgnoreCase(trimmed) ? OPENAI_BASE_URL : trimmed;
  }

  // Quién aceptó un modelo y cuándo.
  private record Acceptance(UUID by, Instant at) { }
}
