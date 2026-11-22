package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorNoticePort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** JDBC de los avisos de cambio de evaluador (V219) y del modelo fijado en
 * {@code course_function_model_config}. */
@Repository
public class CourseEvaluatorNoticeRepository implements CourseEvaluatorNoticePort {
  /** Cursos que ya usan IA: con calibración activa o alguna nota publicada. */
  private static final String COURSES_USING_AI = "select course_id as course from llm.active_calibrations"
      + " union select course_cohort_id from llm.published_evaluations";
  /** Fija el anterior en los cursos de la organización sin evaluador propio. */
  private static final String PIN = "insert into llm.course_function_model_config"
      + " (course_cohort_id, function, model_deployment_id, activation_state, updated_by_user_id)"
      + " select u.course, 'evaluator', ?, 'ACTIVE', ? from (" + COURSES_USING_AI + ") u"
      + " where u.course is not null" + ofOrganization("u.course")
      + " and not exists (select 1 from llm.course_function_model_config c"
      + " where c.course_cohort_id = u.course and c.function = 'evaluator')";
  /** Abre o refresca el aviso de cada curso que rige con un evaluador propio
   * activo (fijado al activar su calibración, o por el cambio del global) distinto
   * del nuevo global: solo ahí el administrador propone otro modelo. */
  private static final String NOTICE = "insert into llm.course_evaluator_change_notices"
      + " (course_cohort_id, kept_deployment_id, offered_deployment_id, created_by_user_id)"
      + " select c.course_cohort_id, c.model_deployment_id, ?, ? from llm.course_function_model_config c"
      + " where c.function = 'evaluator' and c.activation_state = 'ACTIVE' and c.enabled"
      + " and c.model_deployment_id <> ?"
      + " and c.course_cohort_id in (" + COURSES_USING_AI + ")" + ofOrganization("c.course_cohort_id")
      + " on conflict (course_cohort_id) where resolved_at is null do update set"
      + " kept_deployment_id = excluded.kept_deployment_id,"
      + " offered_deployment_id = excluded.offered_deployment_id,"
      + " created_at = now(), created_by_user_id = excluded.created_by_user_id";
  /** Un propio pendiente sin previo rige con el global: lo conserva. */
  private static final String KEEP_PREVIOUS = "update llm.course_function_model_config c"
      + " set previous_model_deployment_id = ? where c.function = 'evaluator'"
      + " and c.activation_state = 'PENDING_CALIBRATION' and c.previous_model_deployment_id is null"
      + " and c.course_cohort_id in (" + COURSES_USING_AI + ")" + ofOrganization("c.course_cohort_id");
  /** Los avisos sin responder de la organización pasan a ofrecer el nuevo. */
  private static final String REFRESH_NOTICE = "update llm.course_evaluator_change_notices"
      + " set offered_deployment_id = ?, created_at = now(), created_by_user_id = ?"
      + " where resolved_at is null" + ofOrganization("course_cohort_id");
  /** Cierra los avisos cuya oferta ya es el modelo que el curso tiene. */
  private static final String EXPIRE_NOTICE = "update llm.course_evaluator_change_notices"
      + " set resolved_at = now(), decision = 'EXPIRED'"
      + " where resolved_at is null and offered_deployment_id = kept_deployment_id"
      + ofOrganization("course_cohort_id");
  /** Avisa a los cursos fijados en un candidato archivado: les ofrece el global
   * vigente, el que rige para los cursos sin evaluador propio. */
  private static final String NOTIFY_PINNED = "insert into llm.course_evaluator_change_notices"
      + " (course_cohort_id, kept_deployment_id, offered_deployment_id, created_by_user_id)"
      + " select c.course_cohort_id, c.model_deployment_id, f.model_deployment_id, ?"
      + " from llm.course_function_model_config c join llm.function_model_config f"
      + " on f.function = 'evaluator' and f.enabled and f.organization_id = ?"
      + " where c.function = 'evaluator' and c.activation_state = 'ACTIVE' and c.model_deployment_id = ?"
      + " and f.model_deployment_id <> c.model_deployment_id" + ofOrganization("c.course_cohort_id")
      + " on conflict (course_cohort_id) where resolved_at is null do update set"
      + " offered_deployment_id = excluded.offered_deployment_id,"
      + " created_at = now(), created_by_user_id = excluded.created_by_user_id";
  /** Aviso pendiente con los nombres de ambos modelos. */
  private static final String PENDING_NOTICE = "select n.id, n.course_cohort_id, n.kept_deployment_id,"
      + " k.model_id as kept_model, n.offered_deployment_id, o.model_id as offered_model, n.created_at"
      + " from llm.course_evaluator_change_notices n"
      + " join llm.model_deployments k on k.id = n.kept_deployment_id"
      + " join llm.model_deployments o on o.id = n.offered_deployment_id"
      + " where n.course_cohort_id = ? and n.resolved_at is null";

  /** Acceso JDBC. */
  private final JdbcTemplate jdbc;
  /** Organización del admin que cambia el evaluador. */
  private final OrganizationScopeContext organizations;

  /** @param jdbcParam acceso JDBC a la base propia del servicio
   * @param organizationsParam organización del request */
  public CourseEvaluatorNoticeRepository(JdbcTemplate jdbcParam, OrganizationScopeContext organizationsParam) {
    this.jdbc = jdbcParam;
    this.organizations = organizationsParam;
  }

  /** {@inheritDoc} */
  @Override
  public int pinAndNotify(UUID previous, UUID next, UUID actorId) {
    // Solo los cursos de la organización del admin: el global es por organización
    // y sin ella falla, igual que el resto de las escrituras del evaluador.
    UUID organization = organizations.organizationFilter();
    // Dos cambios del global a la vez se encolan: el fijado y el aviso salen
    // de uno solo por vez y el modelo mantenido es determinista.
    jdbc.queryForList("select pg_advisory_xact_lock(hashtextextended(?, 0))",
        "course_evaluator_change_notices");
    // Un aviso sin responder pasa a ofrecer el nuevo: un solo cartel por curso.
    jdbc.update(REFRESH_NOTICE, next, actorId, organization);
    // Si el nuevo es el que el curso ya tiene, no hay nada que ofrecer.
    jdbc.update(EXPIRE_NOTICE, organization);
    jdbc.update(KEEP_PREVIOUS, previous, organization);
    int pinned = jdbc.update(PIN, previous, actorId, organization);
    jdbc.update(NOTICE, next, actorId, next, organization);
    return pinned;
  }

  /** {@inheritDoc} */
  @Override
  public int notifyCoursesPinnedTo(UUID archived, UUID actorId) {
    // Igual que el cambio del global: solo los cursos de la organización del admin.
    UUID organization = organizations.organizationFilter();
    return jdbc.update(NOTIFY_PINNED, actorId, organization, archived, organization);
  }

  /** @param courseColumn columna que referencia al curso
   * @return filtro que deja solo los cursos de la organización del admin */
  private static String ofOrganization(String courseColumn) {
    return " and exists (select 1 from llm.course_organizations org"
        + " where org.course_id = " + courseColumn + " and org.organization_id = ?)";
  }

  /** {@inheritDoc} */
  @Override
  public Optional<Notice> pending(UUID courseId) {
    return jdbc.query(PENDING_NOTICE, (rs, row) -> new Notice(
            rs.getObject("id", UUID.class), rs.getObject("course_cohort_id", UUID.class),
            new Model(rs.getObject("kept_deployment_id", UUID.class), rs.getString("kept_model")),
            new Model(rs.getObject("offered_deployment_id", UUID.class), rs.getString("offered_model")),
            rs.getObject("created_at", OffsetDateTime.class).toInstant(), false),
        courseId).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public boolean resolve(Notice notice, String decision, UUID actorId) {
    // Compare-and-set: si el admin refrescó la oferta, no cierra.
    return jdbc.update("update llm.course_evaluator_change_notices set resolved_at = now(), decision = ?,"
        + " resolved_by_user_id = ? where id = ? and resolved_at is null and kept_deployment_id = ?"
        + " and offered_deployment_id = ?", decision, actorId, notice.id(), notice.kept().id(),
        notice.offered().id()) == 1;
  }
}
