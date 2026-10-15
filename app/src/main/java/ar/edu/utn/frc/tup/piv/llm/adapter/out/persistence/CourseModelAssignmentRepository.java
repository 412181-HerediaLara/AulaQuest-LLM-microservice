package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Modelos por función de cada curso (ADR-027 §4, V139): sin fila el curso usa
 * la configuración global; volver a la global es borrar la fila. */
@Repository
public class CourseModelAssignmentRepository {
  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio */
  public CourseModelAssignmentRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** @param course curso
   * @param function función en minúscula ({@code tutor}, {@code embedding}…)
   * @return la asignación del curso, si la reemplazó */
  public Optional<Assignment> find(UUID course, String function) {
    var rows = jdbc.query(
        "select model_deployment_id,activation_state from llm.course_function_model_config"
            + " where course_cohort_id=? and function=?",
        (rs, row) -> new Object[] {rs.getObject("model_deployment_id", UUID.class), rs.getString("activation_state")},
        course, function);
    if (rows.isEmpty()) {
      return Optional.empty();
    }
    List<UUID> backups = jdbc.queryForList(
        "select model_deployment_id from llm.course_function_model_backups"
            + " where course_cohort_id=? and function=? order by priority",
        UUID.class, course, function);
    return Optional.of(new Assignment((UUID) rows.getFirst()[0], backups, (String) rows.getFirst()[1]));
  }

  /** Reemplaza la asignación del curso para la función (principal y respaldos).
   * @param course curso
   * @param function función en minúscula
   * @param assignment principal, respaldos en orden y estado de activación
   * @param actor usuario que la cambia */
  @Transactional
  public void replace(UUID course, String function, Assignment assignment, UUID actor) {
    jdbc.update(
        "insert into llm.course_function_model_config(course_cohort_id,function,model_deployment_id,"
            + "activation_state,updated_by_user_id) values(?,?,?,?,?) on conflict (course_cohort_id,function)"
            + " do update set model_deployment_id=excluded.model_deployment_id,"
            + "activation_state=excluded.activation_state,enabled=true,updated_at=now(),"
            + "updated_by_user_id=excluded.updated_by_user_id",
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

  /** Vuelve a la configuración global (borra también los respaldos, en cascada).
   * @param course curso
   * @param function función en minúscula
   * @return si había una asignación del curso */
  public boolean delete(UUID course, String function) {
    return jdbc.update("delete from llm.course_function_model_config where course_cohort_id=? and function=?",
        course, function) > 0;
  }

  /** Indicador "N cursos lo personalizan" de Modelos LLM.
   * @return qué cursos reemplazan cada función */
  public List<CourseOverride> overrides() {
    return jdbc.query(
        "select upper(function) fn,course_cohort_id,activation_state from llm.course_function_model_config"
            + " order by function,course_cohort_id",
        (rs, row) -> new CourseOverride(
            rs.getString("fn"), rs.getObject("course_cohort_id", UUID.class), rs.getString("activation_state")));
  }

  /** Datos para validar que un modelo se puede usar en un curso.
   * @param deploymentIds modelos a validar
   * @return estado, credencial, curso de la credencial y tipo de cada modelo */
  public List<Candidate> candidates(List<UUID> deploymentIds) {
    if (deploymentIds.isEmpty()) {
      return List.of();
    }
    String in = String.join(",", java.util.Collections.nCopies(deploymentIds.size(), "?"));
    return jdbc.query(
        "select d.id dep,d.state::text dep_state,d.candidate_archived_at is null live,c.id cred,"
            + "c.state::text cred_state,c.course_cohort_id course,coalesce(d.capabilities->>'kind','chat') kind"
            + " from llm.model_deployments d"
            + " join llm.provider_credentials c on c.id=d.credential_id where d.id in (" + in + ")",
        (rs, row) -> new Candidate(
            rs.getObject("dep", UUID.class),
            "ENABLED".equals(rs.getString("dep_state")) && rs.getBoolean("live")
                && "ACTIVE".equals(rs.getString("cred_state")),
            rs.getObject("cred", UUID.class), rs.getObject("course", UUID.class),
            rs.getString("kind").toLowerCase(Locale.ROOT)),
        deploymentIds.toArray());
  }

  /** @param principal modelo principal
   * @param backups respaldos en orden de prioridad
   * @param activationState {@code ACTIVE} o {@code PENDING_CALIBRATION} */
  public record Assignment(UUID principal, List<UUID> backups, String activationState) {
    /** Copia defensiva de los respaldos. */
    public Assignment {
      backups = List.copyOf(backups);
    }
  }

  /** @param function función en mayúscula
   * @param courseCohortId curso que la reemplaza
   * @param activationState estado de activación */
  public record CourseOverride(String function, UUID courseCohortId, String activationState) { }

  /** @param id modelo
   * @param usable si el modelo y su credencial están habilitados
   * @param credentialId proveedor configurado
   * @param courseCohortId curso de la credencial, o {@code null} si es global
   * @param kind {@code chat} o {@code embedding} */
  public record Candidate(UUID id, boolean usable, UUID credentialId, UUID courseCohortId, String kind) { }
}
