package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Adaptador JDBC de las asignaciones de modelo por curso (ADR-027 §4, V139).
 * Los cursos que se listan y los modelos elegibles son de la organización de
 * la llamada. */
@Repository
public class CourseModelAssignmentRepository implements CourseModelAssignmentPort {
  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;
  /** Organización de la llamada. */
  private final OrganizationScopeContext organizations;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio
   * @param organizationsParam organización de la llamada */
  public CourseModelAssignmentRepository(JdbcTemplate jdbcParam, OrganizationScopeContext organizationsParam) {
    this.jdbc = jdbcParam;
    this.organizations = organizationsParam;
  }

  /** @param course curso
   * @param function función en minúscula ({@code tutor}, {@code embedding}…)
   * @return la asignación del curso, si la reemplazó */
  @Override
  public Optional<Assignment> find(UUID course, String function) {
    var rows = jdbc.query(
        "select model_deployment_id,activation_state,updated_by_user_id,updated_at"
            + " from llm.course_function_model_config where course_cohort_id=? and function=?",
        (rs, row) -> new Row(rs.getObject("model_deployment_id", UUID.class), rs.getString("activation_state"),
            rs.getObject("updated_by_user_id", UUID.class), rs.getTimestamp("updated_at").toInstant()),
        course, function);
    if (rows.isEmpty()) {
      return Optional.empty();
    }
    List<UUID> backups = jdbc.queryForList(
        "select model_deployment_id from llm.course_function_model_backups"
            + " where course_cohort_id=? and function=? order by priority",
        UUID.class, course, function);
    var row = rows.getFirst();
    return Optional.of(new Assignment(row.principal(), backups, row.state(), row.assignedBy(), row.assignedAt()));
  }

  /** Reemplaza la asignación del curso para la función (principal y respaldos).
   * @param course curso
   * @param function función en minúscula
   * @param assignment principal, respaldos en orden y estado de activación
   * @param actor usuario que la cambia */
  @Transactional
  @Override
  public void replace(UUID course, String function, Assignment assignment, UUID actor) {
    jdbc.update(
        "insert into llm.course_function_model_config(course_cohort_id,function,model_deployment_id,"
            + "activation_state,updated_by_user_id) values(?,?,?,?,?) on conflict (course_cohort_id,function)"
            + " do update set model_deployment_id=excluded.model_deployment_id,"
            + "activation_state=excluded.activation_state,enabled=true,updated_at=now(),"
            + "updated_by_user_id=excluded.updated_by_user_id,"
            // Tarea 10137: un evaluador nuevo pendiente guarda el que estaba
            // activo para seguir usándolo hasta que se calibre; si ya había uno
            // pendiente, conserva el anterior que tenía.
            + "previous_model_deployment_id=case when excluded.activation_state<>'PENDING_CALIBRATION' then null"
            + " when llm.course_function_model_config.activation_state='ACTIVE'"
            + " then llm.course_function_model_config.model_deployment_id"
            + " else llm.course_function_model_config.previous_model_deployment_id end",
        course, function, assignment.principal(), assignment.activationState(), actor);
    jdbc.update("delete from llm.course_function_model_backups where course_cohort_id=? and function=?",
        course, function);
    for (int i = 0; i < assignment.backups().size(); i++) {
      jdbc.update(
          "insert into llm.course_function_model_backups(course_cohort_id,function,priority,model_deployment_id)"
              + " values(?,?,?,?)",
          course, function, i + 1, assignment.backups().get(i));
    }
  }

  /** Activa la asignación pendiente de calibración del curso, solo si su modelo
   * principal es el que se calibró (ADR-027, diseño §9.3).
   * @param course curso
   * @param function función en minúscula
   * @param deployment modelo con el que corrió la calibración activada
   * @return si había una asignación pendiente con ese modelo y quedó activa */
  @Override
  public boolean activatePending(UUID course, String function, UUID deployment) {
    return jdbc.update(
        "update llm.course_function_model_config set activation_state='ACTIVE',updated_at=now(),"
            + "previous_model_deployment_id=null"
            + " where course_cohort_id=? and function=? and model_deployment_id=?"
            + " and activation_state='PENDING_CALIBRATION'",
        course, function, deployment) > 0;
  }

  /** Vuelve a la configuración global (borra también los respaldos, en cascada).
   * @param course curso
   * @param function función en minúscula
   * @return si había una asignación del curso */
  @Override
  @Transactional
  public boolean delete(UUID course, String function) {
    boolean deleted = jdbc.update(
        "delete from llm.course_function_model_config where course_cohort_id=? and function=?",
        course, function) > 0;
    if (deleted && "evaluator".equals(function)) {
      // Vuelve al global: el aviso del cambio de evaluador ya no ofrece nada.
      jdbc.update("update llm.course_evaluator_change_notices set resolved_at = now(), decision = 'EXPIRED'"
          + " where course_cohort_id = ? and resolved_at is null", course);
    }
    return deleted;
  }

  /** Indicador "N cursos lo personalizan" de Modelos LLM.
   * @return qué cursos reemplazan cada función */
  @Override
  public List<CourseOverride> overrides() {
    return jdbc.query(
        "select upper(function) fn,course_cohort_id,activation_state from llm.course_function_model_config f"
            + " where f.course_cohort_id in (select course_id from llm.course_organizations where organization_id=?)"
            + " order by function,course_cohort_id",
        (rs, row) -> new CourseOverride(
            rs.getString("fn"), rs.getObject("course_cohort_id", UUID.class), rs.getString("activation_state")),
        organizations.organizationFilter());
  }

  /** Datos para validar que un modelo se puede usar en un curso.
   * @param deploymentIds modelos a validar
   * @return estado, credencial, curso de la credencial y tipo de cada modelo */
  @Override
  public List<Candidate> candidates(List<UUID> deploymentIds) {
    if (deploymentIds.isEmpty()) {
      return List.of();
    }
    String in = String.join(",", java.util.Collections.nCopies(deploymentIds.size(), "?"));
    return jdbc.query(
        "select d.id dep,d.state::text dep_state,d.candidate_archived_at is null live,c.id cred,"
            + "c.state::text cred_state,c.course_cohort_id course,coalesce(d.capabilities->>'kind','chat') kind,"
            + "d.provider_key provider,d.model_id,lower(d.provider_key)=lower(c.provider_key) same_provider,c.owner_user_id owner"
            + " from llm.model_deployments d"
            // Un modelo de otra organización se ve como inexistente; los personales
            // no tienen organización y el servicio decide por su alcance.
            + " join llm.provider_credentials c on c.id=d.credential_id where d.id in (" + in + ")"
            + " and (c.organization_id=? or c.scope='USER')",
        (rs, row) -> new Candidate(
            rs.getObject("dep", UUID.class),
            "ENABLED".equals(rs.getString("dep_state")) && rs.getBoolean("live")
                && "ACTIVE".equals(rs.getString("cred_state")) && rs.getBoolean("same_provider"),
            new CourseModelAssignmentPort.CandidateKey(rs.getObject("cred", UUID.class),
                rs.getObject("course", UUID.class), rs.getObject("owner", UUID.class)),
            rs.getString("kind").toLowerCase(Locale.ROOT), rs.getString("provider"), rs.getString("model_id")),
        java.util.stream.Stream.concat(deploymentIds.stream(), java.util.stream.Stream.of(organizations.organizationFilter()))
            .toArray());
  }

  /** Fila de la asignación de una función en un curso.
   * @param principal modelo principal
   * @param state estado de activación
   * @param assignedBy quién la cambió por última vez
   * @param assignedAt cuándo */
  private record Row(UUID principal, String state, UUID assignedBy, java.time.Instant assignedAt) { }
}
