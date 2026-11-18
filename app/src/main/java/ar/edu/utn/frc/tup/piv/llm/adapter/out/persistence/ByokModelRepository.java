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
  /** URL base fija con la que se guarda la key de OpenAI de un alumno. */
  private static final String OPENAI_BASE_URL = "https://api.openai.com/v1";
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
      "select coalesce(c.provider_key,d.provider_key) provider_key,c.public_configuration->>'baseUrl' base_url,"
          + "d.id deployment_id,d.model_id,"
          + "coalesce(b.tutor_enabled,false) tutor_enabled,coalesce(b.code_agent_enabled,false) code_agent_enabled,"
          + "b.retention_class,coalesce(b.accepted_for_assisted_levels,false) accepted,b.accepted_by,b.accepted_at,"
          + "coalesce(b.probe_mode,'MODELS') probe_mode from llm.model_deployments d"
          + " left join llm.provider_credentials c on c.id=d.credential_id"
          + " left join llm.byok_enabled_model b on b.deployment_id=d.id and b.organization_id=?"
          + " where d.state='ENABLED' and d.candidate_archived_at is null"
          + " and coalesce(d.capabilities->>'kind','chat')='chat'"
          + " and ((d.credential_id is not null and c.state='ACTIVE'"
          + "   and c.scope in ('GLOBAL','COURSE') and c.organization_id=?"
          + "   and c.provider_key in ('openai-compatible','gemini','anthropic'))"
          + "  or (d.provider_key='chatgpt-codex' and d.credential_id is null and d.organization_id=?))";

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
    return jdbc.query(DEPLOYMENTS_SQL, (rs, row) -> model(rs), organizationId, organizationId, organizationId).stream()
        .filter(Objects::nonNull).toList();
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public void replace(UUID organizationId, List<Mark> marks, UUID actor, Instant at) {
    Map<UUID, Acceptance> previous = new HashMap<>();
    jdbc.query("select deployment_id,accepted_for_assisted_levels,accepted_by,accepted_at"
        + " from llm.byok_enabled_model where organization_id=? and accepted_for_assisted_levels",
        rs -> {
          previous.put(rs.getObject(DEPLOYMENT_ID, UUID.class), new Acceptance(rs.getObject("accepted_by", UUID.class),
              rs.getTimestamp("accepted_at").toInstant()));
        }, organizationId);
    jdbc.update("delete from llm.byok_enabled_model where organization_id=?", organizationId);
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
    return jdbc.query(DEPLOYMENTS_BASE + " and d.id=?", (rs, row) -> model(rs),
        organizationId, organizationId, organizationId, deploymentId).stream()
        .filter(Objects::nonNull).filter(model -> CODEX.equals(model.provider())).findFirst();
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
    return jdbc.update("update llm.model_deployments set state='DISABLED' where id=? and provider_key=?"
        + " and credential_id is null and organization_id=?", deploymentId, CODEX, organizationId) > 0;
  }

  /** Borra dentro de un savepoint: si una FK lo impide, la transacción
   * sigue sana para la baja lógica.
   * @param connection conexión de la transacción en curso
   * @param organizationId organización del catálogo
   * @param deploymentId despliegue a borrar
   * @return si se borró; {@code null} si la fila está referenciada
   * @throws SQLException si falla por otro motivo que una FK */
  private static Boolean deleteUnreferenced(Connection connection, UUID organizationId, UUID deploymentId)
      throws SQLException {
    Savepoint attempt = connection.setSavepoint();
    Object[] args = {deploymentId, CODEX, organizationId};
    try (PreparedStatement delete = connection.prepareStatement("delete from llm.model_deployments where id=?"
        + " and provider_key=? and credential_id is null and organization_id=?")) {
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

  // La URL con la que se guarda la key del alumno: la fija de OpenAI, o la del
  // despliegue sin barra final. Gemini y Anthropic no tienen URL configurable.
  private static String baseUrlOf(String providerKey, String configured) {
    if (!ByokProviderId.OPENAI_COMPATIBLE.equals(providerKey) || configured == null || configured.isBlank()) {
      return null;
    }
    String trimmed = configured.trim().replaceFirst("/+$", "");
    return RetentionClass.OPENAI_HOST.equals(ByokProviderId.host(trimmed)) ? OPENAI_BASE_URL : trimmed;
  }

  // Quién aceptó un modelo y cuándo.
  private record Acceptance(UUID by, Instant at) { }
}
