package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationTeamReadPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Lee, en una consulta, el modelo de cada función del equipo con su credencial
 * y sus límites. Solo ve las asignaciones de la organización de la llamada. */
@Repository
public class JdbcEvaluationTeamReadAdapter implements EvaluationTeamReadPort {
  /** Asignación, deployment y credencial de las funciones pedidas. */
  private static final String SELECT = "select f.function,d.id,d.credential_id,c.display_name,d.provider_key,"
      + "d.model_id,d.capabilities->>'context_window_tokens' as context_window_tokens,"
      + "d.capabilities->>'source' as limits_source"
      + " from llm.function_model_config f"
      + " join llm.model_deployments d on d.id=f.model_deployment_id"
      + " join llm.provider_credentials c on c.id=d.credential_id"
      + " where f.organization_id=? and f.function in (%s)";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;
  /** Organización de la llamada. */
  private final OrganizationScopeContext organizations;

  /** @param jdbcParam plantilla JDBC del datasource propio
   * @param organizationsParam organización de la llamada */
  public JdbcEvaluationTeamReadAdapter(JdbcTemplate jdbcParam, OrganizationScopeContext organizationsParam) {
    this.jdbc = jdbcParam;
    this.organizations = organizationsParam;
  }

  /** {@inheritDoc} */
  @Override
  public List<Member> read(List<ModelFunction> functions) {
    if (functions.isEmpty()) {
      return List.of();
    }
    var args = new java.util.ArrayList<Object>();
    args.add(organizations.organizationFilter());
    functions.forEach(function -> args.add(function.name().toLowerCase(Locale.ROOT)));
    String marks = String.join(",", java.util.Collections.nCopies(functions.size(), "?"));
    return jdbc.query(SELECT.formatted(marks), (rs, n) -> new Member(
        ModelFunction.valueOf(rs.getString("function").toUpperCase(Locale.ROOT)),
        rs.getObject("id", UUID.class), rs.getObject("credential_id", UUID.class),
        rs.getString("display_name"), rs.getString("provider_key"), rs.getString("model_id"),
        rs.getString("context_window_tokens"), rs.getString("limits_source")), args.toArray());
  }
}
