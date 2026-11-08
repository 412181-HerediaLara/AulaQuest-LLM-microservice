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
  /** First half of the pin: fixes the global as previous for courses without their own. */
  private static final String PIN_HEAD = "with pinned as (insert into llm.course_function_model_config"
      + " (course_cohort_id, function, model_deployment_id, activation_state, updated_by_user_id)"
      + " select u.course, 'evaluator', ?, 'ACTIVE', ? from (" + COURSES_USING_AI + ") u"
      + " where u.course is not null";
  /** Second half of the pin: opens or refreshes the notice of each fixed course. */
  private static final String PIN_TAIL = " and not exists (select 1 from llm.course_function_model_config c"
      + " where c.course_cohort_id = u.course and c.function = 'evaluator')"
      + " returning course_cohort_id)"
      + " insert into llm.course_evaluator_change_notices"
      + " (course_cohort_id, kept_deployment_id, offered_deployment_id, created_by_user_id)"
      + " select course_cohort_id, ?, ?, ? from pinned"
      + " on conflict (course_cohort_id) where resolved_at is null do update set"
      + " kept_deployment_id = excluded.kept_deployment_id,"
      + " offered_deployment_id = excluded.offered_deployment_id,"
      + " created_at = now(), created_by_user_id = excluded.created_by_user_id";
  /** Pin for the whole platform: every course without its own evaluator. */
  private static final String PIN = PIN_HEAD + PIN_TAIL;
  /** Pin restricted to the courses of the admin's organization. */
  private static final String PIN_SCOPED = PIN_HEAD + ofOrganization("u.course") + PIN_TAIL;
  /** Un propio pendiente sin previo rige con el global: lo conserva. */
  private static final String KEEP_PREVIOUS = "update llm.course_function_model_config c"
      + " set previous_model_deployment_id = ? where c.function = 'evaluator'"
      + " and c.activation_state = 'PENDING_CALIBRATION' and c.previous_model_deployment_id is null"
      + " and c.course_cohort_id in (" + COURSES_USING_AI + ")";
  /** Keeps the previous evaluator only for the courses of the admin's organization. */
  private static final String KEEP_PREVIOUS_SCOPED = KEEP_PREVIOUS + ofOrganization("c.course_cohort_id");
  /** Refresh of the pending notices: the unanswered notice starts offering the new model. */
  private static final String REFRESH_NOTICE = "update llm.course_evaluator_change_notices"
      + " set offered_deployment_id = ?, created_at = now(), created_by_user_id = ?"
      + " where resolved_at is null";
  /** Refresh restricted to the pending notices of the admin's organization. */
  private static final String REFRESH_NOTICE_SCOPED = REFRESH_NOTICE + ofOrganization("course_cohort_id");
  /** Expiration of the notices whose offer no longer differs from the kept model. */
  private static final String EXPIRE_NOTICE = "update llm.course_evaluator_change_notices"
      + " set resolved_at = now(), decision = 'EXPIRED'"
      + " where resolved_at is null and offered_deployment_id = kept_deployment_id";
  /** Expiration restricted to the notices of the admin's organization. */
  private static final String EXPIRE_NOTICE_SCOPED = EXPIRE_NOTICE + ofOrganization("course_cohort_id");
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
    // El admin cambia el evaluador de los cursos de su organización: los de otra no se
    // fijan ni se avisan. Sin organización en el contexto rige toda la plataforma.
    // Dos cambios del global a la vez se encolan: el fijado y el aviso salen
    // de uno solo por vez y el modelo mantenido es determinista.
    jdbc.queryForList("select pg_advisory_xact_lock(hashtextextended(?, 0))",
        "course_evaluator_change_notices");
    UUID organization = organizations.optionalOrganizationFilter().orElse(null);
    boolean scoped = organization != null;
    // Un aviso sin responder pasa a ofrecer el nuevo: un solo cartel por curso.
    jdbc.update(scoped ? REFRESH_NOTICE_SCOPED : REFRESH_NOTICE,
        scoped ? new Object[] {next, actorId, organization} : new Object[] {next, actorId});
    // Si el nuevo es el que el curso ya tiene, no hay nada que ofrecer.
    if (scoped) {
      jdbc.update(EXPIRE_NOTICE_SCOPED, organization);
    } else {
      jdbc.update(EXPIRE_NOTICE);
    }
    jdbc.update(scoped ? KEEP_PREVIOUS_SCOPED : KEEP_PREVIOUS,
        scoped ? new Object[] {previous, organization} : new Object[] {previous});
    return jdbc.update(scoped ? PIN_SCOPED : PIN,
        scoped ? new Object[] {previous, actorId, organization, previous, next, actorId}
            : new Object[] {previous, actorId, previous, next, actorId});
  }

  /** @param courseColumn column that references the course
   * @return filter that keeps only the courses of the admin's organization */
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
            rs.getObject("created_at", OffsetDateTime.class).toInstant()),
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
