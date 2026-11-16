package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.FunctionModelNotAssignedException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** La asignación de función referencia un deployment, nunca un par de strings
 * provider/model. Cada
 * organización tiene la suya: se lee y se escribe la de la organización de la
 * llamada, y sin organización responde el 404 genérico.
 */
@Repository
public class FunctionModelConfigRepository implements FunctionModelAssignmentPort {
  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** Organización de la llamada. */
  private final OrganizationScopeContext organizations;

  /**
   * @param jdbcParam plantilla JDBC del datasource propio del servicio.
   * @param organizationsParam organización de la llamada.
   */
  public FunctionModelConfigRepository(JdbcTemplate jdbcParam, OrganizationScopeContext organizationsParam) {
    this.jdbc = jdbcParam;
    this.organizations = organizationsParam;
  }

  /**
   * Busca la configuración de modelo asignada a una función.
   *
   * @param function función a consultar.
   * @return la configuración asignada, si existe.
   */
  public Optional<Config> find(ModelFunction function) {
    return jdbc
        .query(
            "select model_deployment_id,enabled from llm.function_model_config"
                + " where organization_id=? and function=?",
            (rs, n) -> new Config(rs.getObject(1, UUID.class), rs.getBoolean(2)),
            organizations.organizationFilter(), key(function))
        .stream()
        .findFirst();
  }

  /** ADR-027: la del curso si la reemplazó y está activa; si no, la global.
   * @param function función a consultar
   * @param courseCohortId curso de la llamada, o {@code null}
   * @return la configuración que rige para ese curso */
  public Optional<Config> find(ModelFunction function, UUID courseCohortId) {
    if (courseCohortId == null) {
      return find(function);
    }
    var course = courseConfig(function, courseCohortId);
    return course.isPresent() ? course : find(function);
  }

  // Tarea 10137: con un evaluador nuevo pendiente de calibración rige el
  // anterior del curso, si tenía uno; si no, la configuración global.
  private Optional<Config> courseConfig(ModelFunction function, UUID courseCohortId) {
    return jdbc.query(
            "select case when activation_state='ACTIVE' then model_deployment_id"
                + " else previous_model_deployment_id end,enabled from llm.course_function_model_config"
                + " where course_cohort_id=? and function=?"
                + " and (activation_state='ACTIVE' or previous_model_deployment_id is not null)",
            (rs, n) -> new Config(rs.getObject(1, UUID.class), rs.getBoolean(2)),
            courseCohortId, key(function))
        .stream()
        .findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public boolean courseOverrides(ModelFunction function, UUID courseCohortId) {
    return courseCohortId != null && courseConfig(function, courseCohortId).isPresent();
  }

  /** {@inheritDoc} */
  @Override
  public Optional<UUID> findDeploymentId(ModelFunction function) {
    return find(function).map(Config::modelDeploymentId);
  }

  /** Finds the function assignment as an application model.
   * @param function configured model function
   * @return configuration when assigned */
  @Override
  public Optional<FunctionModelConfiguration> findConfiguration(ModelFunction function) {
    return find(function)
        .map(config -> new FunctionModelConfiguration(config.modelDeploymentId(), config.enabled()));
  }

  /** ADR-027: la del curso si la reemplazó; si no, la global.
   * @param function función a consultar
   * @param courseCohortId curso de la llamada, o {@code null}
   * @return la configuración que rige para ese curso */
  @Override
  public Optional<FunctionModelConfiguration> findConfiguration(ModelFunction function, UUID courseCohortId) {
    return find(function, courseCohortId)
        .map(config -> new FunctionModelConfiguration(config.modelDeploymentId(), config.enabled()));
  }

  /** {@inheritDoc} */
  @Override
  public boolean enabled(ModelFunction function) {
    return find(function).orElseThrow(() -> new FunctionModelNotAssignedException(function))
        .enabled();
  }

  /**
   * Asigna o reemplaza el modelo desplegado para una función, habilitándola.
   *
   * @param function función a asignar.
   * @param deploymentId modelo desplegado a asignar.
   * @param actor identidad de quien realiza la asignación.
   */
  @Override
  public void upsert(ModelFunction function, UUID deploymentId, CallerIdentity actor) {
    jdbc.update(
        "insert into"
            + " llm.function_model_config(organization_id,function,model_deployment_id,enabled,updated_at,"
            + "updated_by_user_id)"
            + " values(?,?,?,true,now(),?) on conflict(organization_id,function) do update set"
            + " model_deployment_id=excluded.model_deployment_id,enabled=true,"
            + "updated_at=now(),updated_by_user_id=excluded.updated_by_user_id",
        organizations.organizationForWrite(),
        key(function),
        deploymentId,
        actor.delegatedUserId());
  }

  /** Reemplaza el principal conservando el estado habilitado de la configuración
   * existente.
   * @param function función objetivo
   * @param deploymentId nuevo principal
   * @param actor llamador */
  @Override
  public void upsertPreservingEnabled(ModelFunction function, UUID deploymentId, CallerIdentity actor) {
    jdbc.update(
        "insert into llm.function_model_config(organization_id,function,model_deployment_id,enabled,updated_at,"
            + "updated_by_user_id)"
            + " values(?,?,?,true,now(),?) on conflict(organization_id,function) do update set"
            + " model_deployment_id=excluded.model_deployment_id,updated_at=now(),"
            + "updated_by_user_id=excluded.updated_by_user_id",
        organizations.organizationForWrite(), key(function), deploymentId, actor.delegatedUserId());
  }

  private String key(ModelFunction function) {
    return function.name().toLowerCase(Locale.ROOT);
  }

  /** {@inheritDoc} */
  @Override
  public void delete(ModelFunction function) {
    jdbc.update("delete from llm.function_model_config where organization_id=? and function=?",
        organizations.organizationFilter(), key(function));
  }

  /**
   * @param modelDeploymentId modelo desplegado asignado a la función.
   * @param enabled si la función está habilitada.
   */
  public record Config(UUID modelDeploymentId, boolean enabled) {
    /** @return la asignación como modelo de aplicación, para el resolver */
    public FunctionModelConfiguration toConfiguration() {
      return new FunctionModelConfiguration(modelDeploymentId, enabled);
    }
  }
}
