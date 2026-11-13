package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Marcas BYOK por modelo del sistema, por organización. */
@Repository
public class ByokModelRepository implements ByokModelPort {
  /** Despliegues activos de chat de las keys de la organización. Un {@code
   * openai-compatible} solo cuenta si apunta a OpenAI, como en la política
   * del curso. */
  private static final String DEPLOYMENTS_SQL =
      "select case when c.provider_key='gemini' then 'gemini' else 'openai' end provider,"
          + "d.id deployment_id,d.model_id,coalesce(b.tutor_enabled,false) tutor_enabled,"
          + "coalesce(b.code_agent_enabled,false) code_agent_enabled from llm.model_deployments d"
          + " join llm.provider_credentials c on c.id=d.credential_id"
          + " left join llm.byok_enabled_model b on b.deployment_id=d.id and b.organization_id=?"
          + " where d.state='ENABLED' and c.state='ACTIVE' and d.candidate_archived_at is null"
          + " and coalesce(d.capabilities->>'kind','chat')='chat'"
          + " and c.scope in ('GLOBAL','COURSE') and c.organization_id=?"
          + " and (c.provider_key='gemini' or (c.provider_key='openai-compatible'"
          + " and c.public_configuration->>'baseUrl' like 'https://api.openai.com%'))"
          + " order by 1,d.model_id,d.id";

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
        (rs, row) -> new ByokModel(rs.getObject("deployment_id", UUID.class), rs.getString("provider"),
            rs.getString("model_id"), rs.getString("model_id"), rs.getBoolean("tutor_enabled"),
            rs.getBoolean("code_agent_enabled")), organizationId, organizationId).stream()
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
}
