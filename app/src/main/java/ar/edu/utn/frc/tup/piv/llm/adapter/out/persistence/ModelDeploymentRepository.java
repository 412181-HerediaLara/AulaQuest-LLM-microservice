package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EnabledModelDeploymentPort;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Persistencia de los despliegues de modelo habilitados por curso. */
@Repository
public class ModelDeploymentRepository
    implements ModelDeploymentPort, EnabledModelDeploymentPort {
  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio. */
  public ModelDeploymentRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** Lista los modelos desplegados habilitados.
   * @return los modelos habilitados, ordenados por proveedor y modelo */
  @Override
  public List<ModelDeploymentSummary> listEnabledDeployments() {
    try {
      List<ModelDeploymentSummary> list =
          jdbc.query(
              "select d.id, c.provider_key, d.model_id, d.model_version, d.state::text "
                  + "from llm.model_deployments d "
                  + "join llm.provider_credentials c on c.id = d.credential_id "
                  + "where d.state = 'ENABLED' and c.scope = 'GLOBAL' order by c.provider_key, d.model_id",
              (rs, rowNum) ->
                  new ModelDeploymentSummary(
                      rs.getObject("id", UUID.class),
                      rs.getString("provider_key"),
                      rs.getString("model_id"),
                      rs.getString("model_version"),
                      rs.getString("state")));
      if (!list.isEmpty()) {
        return list;
      }
    } catch (Exception ignored) {
      // Fallback if table not ready or in mock mode
    }

    return List.of();
  }

  /** ADR-027: lo que puede elegir el docente: todos los modelos globales
   * habilitados y los de las keys de su curso.
   * @param courseCohortId curso
   * @return modelos habilitados para el curso */
  @Override
  public List<ModelDeploymentSummary> listEnabledForCourse(UUID courseCohortId) {
    return jdbc.query(
        "select d.id, c.provider_key, d.model_id, d.model_version, d.state::text "
            + "from llm.model_deployments d join llm.provider_credentials c on c.id = d.credential_id "
            + "where d.state = 'ENABLED' and c.state = 'ACTIVE' and d.candidate_archived_at is null"
            + " and (c.scope = 'GLOBAL' or c.course_cohort_id = ?) order by c.provider_key, d.model_id",
        (rs, rowNum) ->
            new ModelDeploymentSummary(
                rs.getObject("id", UUID.class),
                rs.getString("provider_key"),
                rs.getString("model_id"),
                rs.getString("model_version"),
                rs.getString("state")),
        courseCohortId);
  }

  /** Resuelve un despliegue por id. Desde la V26
   * (provider_spi_modular_architecture) la asignación función→modelo guarda
   * {@code model_deployment_id}, así que el proveedor y el modelo concreto se
   * leen desde acá y ya no desde {@code function_model_config}.
   * @param deploymentId despliegue a resolver.
   * @return el despliegue si existe. */
  @Override
  public Optional<ModelDeploymentSummary> byId(UUID deploymentId) {
    return jdbc
        .query(
            "select d.id, c.provider_key, d.model_id, d.model_version, d.state::text "
                + "from llm.model_deployments d "
                + "join llm.provider_credentials c on c.id = d.credential_id "
                + "where d.id = ?",
            (rs, rowNum) ->
                new ModelDeploymentSummary(
                    rs.getObject("id", UUID.class),
                    rs.getString("provider_key"),
                    rs.getString("model_id"),
                    rs.getString("model_version"),
                    rs.getString("state")),
            deploymentId)
        .stream()
        .findFirst();
  }
}
