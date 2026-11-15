package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EnabledModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Persistencia de los despliegues de modelo habilitados por curso. Los modelos
 * globales que se ofrecen son los de la organización de la llamada. */
@Repository
public class ModelDeploymentRepository
    implements ModelDeploymentPort, EnabledModelDeploymentPort {
  /** Avisos de atribución que no se pudo resolver. */
  private static final Logger LOG = LoggerFactory.getLogger(ModelDeploymentRepository.class);

  /** Key de cada modelo ya consultado; no cambia nunca. */
  private final java.util.Map<UUID, UUID> credentials = new java.util.concurrent.ConcurrentHashMap<>();

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** Organización de la llamada. */
  private final OrganizationScopeContext organizations;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio.
   * @param organizationsParam organización de la llamada */
  public ModelDeploymentRepository(JdbcTemplate jdbcParam, OrganizationScopeContext organizationsParam) {
    this.jdbc = jdbcParam;
    this.organizations = organizationsParam;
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
                  + "where d.state = 'ENABLED' and c.scope = 'GLOBAL' and c.organization_id = ?"
                  + " order by c.provider_key, d.model_id",
              (rs, rowNum) ->
                  summaryOf(rs),
              organizations.organizationFilter());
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
            + " and (c.scope = 'GLOBAL' and c.organization_id = ? or c.course_cohort_id = ?)"
            + " order by c.provider_key, d.model_id",
        (rs, rowNum) ->
            summaryOf(rs),
        organizations.organizationFilter(), courseCohortId);
  }

  /** {@inheritDoc} Se guarda en memoria: la key de un modelo no cambia. */
  @Override
  public Optional<UUID> credentialOf(UUID deploymentId) {
    if (deploymentId == null) {
      return Optional.empty();
    }
    UUID cached = credentials.get(deploymentId);
    if (cached != null) {
      return Optional.of(cached);
    }
    try {
      var found = jdbc.queryForList(
          "select credential_id from llm.model_deployments where id = ? and credential_id is not null",
          UUID.class, deploymentId).stream().findFirst();
      found.ifPresent(credential -> credentials.put(deploymentId, credential));
      return found;
    } catch (RuntimeException unavailable) {
      // Es atribución (fusible y costo por key): si falla, la llamada sigue con
      // lo del proveedor, pero queda aviso de que saldrá sin key registrada.
      LOG.warn("No se pudo resolver la key del despliegue {} ({}); la llamada sale sin atribución",
          deploymentId, unavailable.getClass().getSimpleName());
      return Optional.empty();
    }
  }

  /** {@inheritDoc} */
  @Override
  public List<CourseModelOption> courseOptions(UUID courseCohortId, UUID viewer) {
    return jdbc.query(
        "select d.id, c.provider_key, d.model_id, d.model_version, d.state::text,"
            + " coalesce(d.capabilities->>'kind','chat') kind, c.id cred, c.display_name, c.scope::text scope,"
            + " c.owner_user_id is not null and c.owner_user_id = ? mine"
            + " from llm.model_deployments d join llm.provider_credentials c on c.id = d.credential_id"
            + " where d.state = 'ENABLED' and c.state = 'ACTIVE' and d.candidate_archived_at is null"
            // Decisión del 2026-10-21: las funciones del curso no usan keys
            // personales.
            + " and (c.scope = 'GLOBAL' and c.organization_id = ? or c.course_cohort_id = ?)"
            + " order by c.provider_key, c.display_name, d.model_id",
        (rs, rowNum) -> new CourseModelOption(
            summaryOf(rs),
            rs.getString("kind").toLowerCase(java.util.Locale.ROOT),
            rs.getObject("cred", UUID.class),
            rs.getString("display_name"),
            rs.getString("scope"),
            rs.getBoolean("mine")),
        viewer, organizations.organizationFilter(), courseCohortId);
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
            "select d.id, coalesce(c.provider_key, d.provider_key) provider_key, d.model_id, d.model_version,"
                + " d.state::text from llm.model_deployments d "
                + "left join llm.provider_credentials c on c.id = d.credential_id "
                + "where d.id = ?",
            (rs, rowNum) ->
                summaryOf(rs),
            deploymentId)
        .stream()
        .findFirst();
  }

  /** Per-deployment request size limit set by an operator.
   * @param deploymentId deployment to read
   * @return the configured {@code max_request_tokens}, or empty when the
   * deployment
   *     has none (no limit is enforced) or does not exist */
  public OptionalInt maxRequestTokens(UUID deploymentId) {
    return jdbc.query("select max_request_tokens from llm.model_deployments where id = ?",
            (rs, rowNum) -> rs.getObject("max_request_tokens", Integer.class), deploymentId)
        .stream().filter(java.util.Objects::nonNull).mapToInt(Integer::intValue).findFirst();
  }

  private static ModelDeploymentSummary summaryOf(java.sql.ResultSet rs) throws java.sql.SQLException {
    return new ModelDeploymentSummary(rs.getObject("id", UUID.class), rs.getString("provider_key"),
        rs.getString("model_id"), rs.getString("model_version"), rs.getString("state"));
  }
}
