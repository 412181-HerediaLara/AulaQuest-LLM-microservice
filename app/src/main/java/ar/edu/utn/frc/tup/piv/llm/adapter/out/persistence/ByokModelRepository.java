package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Marcas BYOK por modelo del sistema, por organización. */
@Repository
public class ByokModelRepository implements ByokModelPort {
  /** Proveedor del catálogo de Codex. */
  private static final String CODEX = "chatgpt-codex";

  /** Despliegues activos de chat de las keys de la organización y del catálogo
   * propio de Codex. Un {@code openai-compatible} solo cuenta si apunta a
   * OpenAI, como en la política del curso. */
  private static final String DEPLOYMENTS_BASE =
      "select case when d.provider_key='chatgpt-codex' then 'chatgpt-codex'"
          + " when c.provider_key='gemini' then 'gemini' else 'openai' end provider,"
          + "d.id deployment_id,d.model_id,coalesce(b.tutor_enabled,false) tutor_enabled,"
          + "coalesce(b.code_agent_enabled,false) code_agent_enabled from llm.model_deployments d"
          + " left join llm.provider_credentials c on c.id=d.credential_id"
          + " left join llm.byok_enabled_model b on b.deployment_id=d.id and b.organization_id=?"
          + " where d.state='ENABLED' and d.candidate_archived_at is null"
          + " and coalesce(d.capabilities->>'kind','chat')='chat'"
          + " and ("
          + "  (d.credential_id is not null and c.state='ACTIVE'"
          + "   and c.scope in ('GLOBAL','COURSE') and c.organization_id=?"
          + "   and (c.provider_key='gemini' or (c.provider_key='openai-compatible'"
          + "     and c.public_configuration->>'baseUrl' like 'https://api.openai.com%')))"
          + "  or (d.provider_key='chatgpt-codex' and d.credential_id is null and d.organization_id=?)"
          + " )";

  /** Consulta del catálogo con sus marcas, ordenada. */
  private static final String DEPLOYMENTS_SQL = DEPLOYMENTS_BASE + " order by 1,d.model_id,d.id";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam plantilla JDBC */
  public ByokModelRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** {@inheritDoc} */
  @Override
  public List<ByokModel> list(UUID organizationId, List<String> admittedProviders) {
    return jdbc.query(DEPLOYMENTS_SQL,
        (rs, row) -> modelOf(rs), organizationId, organizationId, organizationId).stream()
        .filter(model -> admittedProviders.contains(model.provider())).toList();
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public void replace(UUID organizationId, List<Mark> marks, UUID actor, Instant at) {
    jdbc.update("delete from llm.byok_enabled_model where organization_id=?", organizationId);
    for (Mark mark : marks) {
      if (mark.tutorEnabled() || mark.codeAgentEnabled()) {
        jdbc.update("insert into llm.byok_enabled_model(organization_id,deployment_id,tutor_enabled,"
            + "code_agent_enabled,updated_by,updated_at) values(?,?,?,?,?,?)", organizationId, mark.deploymentId(),
            mark.tutorEnabled(), mark.codeAgentEnabled(), actor, Timestamp.from(at));
      }
    }
  }

  /** {@inheritDoc} */
  @Override
  public Set<UUID> existing(UUID organizationId, Set<UUID> deploymentIds, List<String> admittedProviders) {
    return list(organizationId, admittedProviders).stream().map(ByokModel::deploymentId)
        .filter(deploymentIds::contains).collect(Collectors.toSet());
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
    return new ByokModel(deploymentId, CODEX, modelId, modelId, false, false);
  }

  /** {@inheritDoc} */
  @Override
  public Optional<ByokModel> catalogModel(UUID organizationId, UUID deploymentId) {
    return jdbc.query(DEPLOYMENTS_BASE + " and d.id=?", (rs, row) -> modelOf(rs),
        organizationId, organizationId, organizationId, deploymentId).stream()
        .filter(model -> CODEX.equals(model.provider())).findFirst();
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
    try {
      return jdbc.update("delete from llm.model_deployments where id=? and provider_key=?"
              + " and credential_id is null and organization_id=?", deploymentId, CODEX, organizationId) > 0;
    } catch (DataIntegrityViolationException referenced) {
      // Una fila referenciada (p. ej. por una cadena del sistema) no se
      // borra: sale del catálogo con una baja lógica, igual para el curso.
      return jdbc.update("update llm.model_deployments set state='DISABLED' where id=? and provider_key=?"
              + " and credential_id is null and organization_id=?", deploymentId, CODEX, organizationId) > 0;
    }
  }

  private static ByokModel modelOf(java.sql.ResultSet rs) throws java.sql.SQLException {
    return new ByokModel(rs.getObject("deployment_id", UUID.class), rs.getString("provider"),
        rs.getString("model_id"), rs.getString("model_id"), rs.getBoolean("tutor_enabled"),
        rs.getBoolean("code_agent_enabled"));
  }
}
