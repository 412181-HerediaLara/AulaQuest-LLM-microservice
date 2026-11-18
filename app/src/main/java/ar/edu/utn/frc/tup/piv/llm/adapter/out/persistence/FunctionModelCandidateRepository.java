package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelAssignmentCandidatePort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.FunctionModelNotAssignedException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Adaptador JDBC de candidatos ordenados. Nunca expone material de credenciales.
 * La cadena global y los modelos elegibles son los de la organización de la
 * llamada; sin organización responde el 404 genérico. */
@Repository
public class FunctionModelCandidateRepository implements ModelCandidateChainPort, ModelAssignmentCandidatePort {
  /** Columna de habilitación de la consulta de cadena runtime. */
  private static final int RUNTIME_ENABLED_COLUMN = 1;
  /** Columna de prioridad de la consulta de cadena runtime. */
  private static final int RUNTIME_PRIORITY_COLUMN = 2;
  /** Columna de id de deployment de la consulta de cadena runtime. */
  private static final int RUNTIME_DEPLOYMENT_ID_COLUMN = 3;
  /** Columna de provider de la consulta de cadena runtime. */
  private static final int RUNTIME_PROVIDER_KEY_COLUMN = 4;
  /** Columna de modelo de la consulta de cadena runtime. */
  private static final int RUNTIME_MODEL_ID_COLUMN = 5;
  /** Columna de versión de modelo de la consulta de cadena runtime. */
  private static final int RUNTIME_MODEL_VERSION_COLUMN = 6;
  /** Columna de estado de deployment de la consulta de cadena runtime. */
  private static final int RUNTIME_DEPLOYMENT_STATE_COLUMN = 7;
  /** Columna de credencial de la consulta de cadena runtime. */
  private static final int RUNTIME_CREDENTIAL_ID_COLUMN = 8;
  /** Columna de estado de deployment de la consulta de estado vivo. */
  private static final int LIVE_DEPLOYMENT_STATE_COLUMN = 2;
  /** Columna de credencial de la consulta de estado vivo. */
  private static final int LIVE_CREDENTIAL_ID_COLUMN = 3;
  /** Columna de provider de deployment de la consulta de estado vivo. */
  private static final int LIVE_DEPLOYMENT_PROVIDER_KEY_COLUMN = 4;
  /** Columna de modelo de la consulta de estado vivo. */
  private static final int LIVE_MODEL_ID_COLUMN = 5;
  /** Columna que indica la existencia de credencial en la consulta de estado vivo. */
  private static final int LIVE_CREDENTIAL_EXISTS_COLUMN = 6;
  /** Columna de estado de credencial de la consulta de estado vivo. */
  private static final int LIVE_CREDENTIAL_STATE_COLUMN = 7;
  /** Columna de provider de credencial de la consulta de estado vivo. */
  private static final int LIVE_CREDENTIAL_PROVIDER_KEY_COLUMN = 8;
  /** Columna de id de deployment de la consulta administrativa. */
  private static final int ADMIN_DEPLOYMENT_ID_COLUMN = 1;
  /** Columna de estado de deployment de la consulta administrativa. */
  private static final int ADMIN_DEPLOYMENT_STATE_COLUMN = 2;
  /** Columna de credencial de la consulta administrativa. */
  private static final int ADMIN_CREDENTIAL_ID_COLUMN = 3;
  /** Columna de provider de deployment de la consulta administrativa. */
  private static final int ADMIN_DEPLOYMENT_PROVIDER_KEY_COLUMN = 4;
  /** Columna de estado de credencial de la consulta administrativa. */
  private static final int ADMIN_CREDENTIAL_STATE_COLUMN = 5;
  /** Columna de provider de credencial de la consulta administrativa. */
  private static final int ADMIN_CREDENTIAL_PROVIDER_KEY_COLUMN = 6;

  /** Columna del curso de la credencial en la consulta administrativa (ADR-027). */
  private static final int ADMIN_CREDENTIAL_COURSE_COLUMN = 7;
  /** Columna del dueño de la key personal en la consulta administrativa. */
  private static final int ADMIN_CREDENTIAL_OWNER_COLUMN = 8;
  /** Columna del tipo del modelo (chat, embedding o moderation). */
  private static final int ADMIN_KIND_COLUMN = 9;
  /** Cliente JDBC. */
  private final JdbcTemplate jdbc;
  /** Organización de la llamada. */
  private final OrganizationScopeContext organizations;

  /** Cadena global de la organización: principal más respaldos de la función. */
  private static final String GLOBAL_CHAIN =
      "select f.enabled,0 as priority,d.id,d.provider_key,d.model_id,d.model_version,d.state::text,"
          + "d.credential_id from llm.function_model_config f join llm.model_deployments d"
          + " on d.id=f.model_deployment_id"
          + " where f.organization_id=? and f.function=? and d.credential_id is not null"
          + " union all select f.enabled,b.priority,d.id,d.provider_key,d.model_id,"
          + "d.model_version,d.state::text,d.credential_id from llm.function_model_config f"
          + " join llm.function_model_backups b on b.organization_id=f.organization_id and b.function=f.function"
          + " join llm.model_deployments d"
          + " on d.id=b.model_deployment_id"
          + " where f.organization_id=? and f.function=? and d.credential_id is not null order by priority";

  /** Cadena de un curso (ADR-027), solo con la fila activa. */
  private static final String COURSE_CHAIN =
      "select f.enabled,0 as priority,d.id,d.provider_key,d.model_id,d.model_version,d.state::text,"
          + "d.credential_id from llm.course_function_model_config f join llm.model_deployments d"
          + " on d.id=f.model_deployment_id"
          + " where f.course_cohort_id=? and f.function=? and f.activation_state='ACTIVE'"
          + " and d.credential_id is not null"
          + " union all select f.enabled,b.priority,d.id,d.provider_key,d.model_id,d.model_version,d.state::text,"
          + "d.credential_id from llm.course_function_model_config f join llm.course_function_model_backups b"
          + " on b.course_cohort_id=f.course_cohort_id and b.function=f.function"
          + " join llm.model_deployments d on d.id=b.model_deployment_id"
          + " where f.course_cohort_id=? and f.function=? and f.activation_state='ACTIVE'"
          + " and d.credential_id is not null order by priority";

  /** @param jdbcParam cliente JDBC
   * @param organizationsParam organización de la llamada */
  public FunctionModelCandidateRepository(JdbcTemplate jdbcParam, OrganizationScopeContext organizationsParam) {
    this.jdbc = jdbcParam;
    this.organizations = organizationsParam;
  }

  /** Carga el principal y los respaldos opcionales por prioridad. */
  @Override
  public RuntimeChain loadRuntime(ModelFunction function) {
    UUID organization = organizations.organizationFilter();
    var rows = query(GLOBAL_CHAIN, organization, key(function), organization, key(function));
    if (rows.isEmpty() || rows.getFirst().candidate().priority() != 0) {
      throw new FunctionModelNotAssignedException(function);
    }
    return new RuntimeChain(function, rows.getFirst().enabled(), rows.stream().map(Row::candidate).toList());
  }

  /** ADR-027: la cadena del curso si la reemplazó (y está activa); si no, la global.
   * @param function función objetivo
   * @param courseCohortId curso de la llamada, o {@code null}
   * @return la cadena que rige para ese curso */
  @Override
  public RuntimeChain loadRuntime(ModelFunction function, UUID courseCohortId) {
    if (courseCohortId == null) {
      return loadRuntime(function);
    }
    var rows = query(COURSE_CHAIN, courseCohortId, key(function), courseCohortId, key(function));
    if (rows.isEmpty() || rows.getFirst().candidate().priority() != 0) {
      return loadRuntime(function);
    }
    return new RuntimeChain(function, rows.getFirst().enabled(), rows.stream().map(Row::candidate).toList());
  }

  private List<Row> query(String sql, Object... args) {
    return jdbc.query(sql,
        (rs, row) -> new Row(
            rs.getBoolean(RUNTIME_ENABLED_COLUMN),
            new ModelCandidate(
                rs.getInt(RUNTIME_PRIORITY_COLUMN),
                new ModelDeploymentSummary(
                    rs.getObject(RUNTIME_DEPLOYMENT_ID_COLUMN, UUID.class),
                    rs.getString(RUNTIME_PROVIDER_KEY_COLUMN),
                    rs.getString(RUNTIME_MODEL_ID_COLUMN),
                    rs.getString(RUNTIME_MODEL_VERSION_COLUMN),
                    rs.getString(RUNTIME_DEPLOYMENT_STATE_COLUMN)),
                rs.getObject(RUNTIME_CREDENTIAL_ID_COLUMN, UUID.class))),
        args);
  }

  /** Lee el estado mutable del deployment y su credencial. */
  @Override
  public LiveCandidateState readLive(UUID deploymentId) {
    return jdbc.query(
        "select d.id,d.state::text,d.credential_id,d.provider_key,d.model_id,c.id,c.state::text,c.provider_key"
            + " from llm.model_deployments d left join llm.provider_credentials c on c.id=d.credential_id"
            + " where d.id=?",
        (rs, row) ->
            new LiveCandidateState(
                true,
                rs.getString(LIVE_DEPLOYMENT_STATE_COLUMN),
                rs.getObject(LIVE_CREDENTIAL_ID_COLUMN, UUID.class),
                rs.getString(LIVE_DEPLOYMENT_PROVIDER_KEY_COLUMN),
                rs.getString(LIVE_MODEL_ID_COLUMN),
                rs.getObject(LIVE_CREDENTIAL_EXISTS_COLUMN) != null,
                rs.getString(LIVE_CREDENTIAL_STATE_COLUMN),
                rs.getString(LIVE_CREDENTIAL_PROVIDER_KEY_COLUMN)),
        deploymentId).stream().findFirst()
        .orElse(new LiveCandidateState(false, null, null, null, null, false, null, null));
  }

  /** @param function función objetivo */
  @Override
  public void lock(ModelFunction function) {
    jdbc.query("select pg_advisory_xact_lock(hashtextextended(?,0))", rs -> { },
        "llm:model-assignment:" + organizations.organizationFilter() + ":" + function.name());
  }

  /** @param ids ids de deployments
   * @return estado bloqueado en orden UUID */
  @Override
  public List<AdminDeployment> lockDeployments(List<UUID> ids) {
    if (ids.isEmpty()) {
      return List.of();
    }
    String placeholders = String.join(",", java.util.Collections.nCopies(ids.size(), "?"));
    return jdbc.query("select d.id,d.state::text,d.credential_id,d.provider_key,c.state::text,c.provider_key,"
            + "c.course_cohort_id,c.owner_user_id,coalesce(d.capabilities->>'kind','chat')"
            + " from llm.model_deployments d join llm.provider_credentials c on c.id=d.credential_id"
            // Una key ajena se ve como un modelo inexistente; las personales no
            // tienen organización y el servicio las rechaza por su alcance.
            + " where d.id in (" + placeholders + ")"
            + " and (c.organization_id=? or c.scope='USER') order by d.id for share",
        (rs, row) ->
            new AdminDeployment(
                rs.getObject(ADMIN_DEPLOYMENT_ID_COLUMN, UUID.class),
                rs.getString(ADMIN_DEPLOYMENT_STATE_COLUMN),
                rs.getObject(ADMIN_CREDENTIAL_ID_COLUMN, UUID.class),
                rs.getString(ADMIN_DEPLOYMENT_PROVIDER_KEY_COLUMN),
                rs.getString(ADMIN_CREDENTIAL_STATE_COLUMN),
                rs.getString(ADMIN_CREDENTIAL_PROVIDER_KEY_COLUMN),
                rs.getObject(ADMIN_CREDENTIAL_COURSE_COLUMN, UUID.class),
                rs.getObject(ADMIN_CREDENTIAL_OWNER_COLUMN, UUID.class),
                rs.getString(ADMIN_KIND_COLUMN).toLowerCase(Locale.ROOT)),
        java.util.stream.Stream.concat(ids.stream(), java.util.stream.Stream.of(organizations.organizationFilter()))
            .toArray());
  }

  /** @param function función objetivo */
  @Override
  public void deleteBackups(ModelFunction function) {
    jdbc.update("delete from llm.function_model_backups where organization_id=? and function=?",
        organizations.organizationFilter(), key(function));
  }

  /** @param function función objetivo
   * @param priority prioridad del respaldo
   * @param deploymentId identificador del deployment */
  @Override
  public void insertBackup(ModelFunction function, int priority, UUID deploymentId) {
    jdbc.update("insert into llm.function_model_backups(organization_id,function,priority,model_deployment_id)"
            + " values(?,?,?,?)", organizations.organizationForWrite(),
        key(function), priority, deploymentId);
  }

  private static String key(ModelFunction function) {
    return function.name().toLowerCase(Locale.ROOT);
  }

  private record Row(boolean enabled, ModelCandidate candidate) { }

}
