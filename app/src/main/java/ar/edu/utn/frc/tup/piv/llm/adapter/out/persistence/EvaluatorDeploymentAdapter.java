package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Adaptador que implementa {@link EvaluatorDeploymentPort}
 * consultando los despliegues de la base propia de {@code llm-service}.
 */
@Component
public final class EvaluatorDeploymentAdapter implements EvaluatorDeploymentPort {

  /** Acceso JDBC a la base del servicio. */
  private final JdbcTemplate jdbc;
  /** Repositorio de despliegues de modelos. */
  private final ModelDeploymentRepository modelDeploymentRepository;

  /**
   * @param jdbcParam plantilla JDBC del datasource
   * @param modelDeploymentRepositoryParam repositorio de despliegues
   */
  public EvaluatorDeploymentAdapter(
      JdbcTemplate jdbcParam,
      ModelDeploymentRepository modelDeploymentRepositoryParam) {
    this.jdbc = Objects.requireNonNull(jdbcParam, "jdbc is required");
    this.modelDeploymentRepository = Objects.requireNonNull(
        modelDeploymentRepositoryParam, "modelDeploymentRepository is required");
  }

  @Override
  public Optional<ModelDeploymentSummary> resolveActiveEvaluator() {
    String sql = """
        select d.id, c.provider_key, d.model_id, d.model_version, d.state::text
        from llm.model_deployments d
        join llm.provider_credentials c on c.id = d.credential_id
        where d.evaluator_state = 'ACTIVE'
        limit 1
        """;
    return jdbc.query(
        sql,
        (rs, rowNum) -> new ModelDeploymentSummary(
            rs.getObject("id", UUID.class),
            rs.getString("provider_key"),
            rs.getString("model_id"),
            rs.getString("model_version"),
            rs.getString("state")))
        .stream()
        .findFirst();
  }

  @Override
  public Optional<ModelDeploymentSummary> resolveDeployment(UUID deploymentId) {
    return modelDeploymentRepository.byId(deploymentId);
  }
}
