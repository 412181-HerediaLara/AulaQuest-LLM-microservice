package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Política de cada curso para la key del alumno y sus modelos fijados. */
@Repository
public class CourseStudentKeyPolicyRepository implements CourseStudentKeyPolicyPort {
  /** Despliegues activos de chat de keys globales de la organización o del curso. Un
   * {@code openai-compatible} solo cuenta si apunta a OpenAI: otro servicio con
   * ese protocolo no puede recibir la key de OpenAI del alumno. */
  private static final String AVAILABLE_SQL =
      "select case when c.provider_key='gemini' then 'gemini' else 'openai' end provider,"
          + "d.id deployment_id,d.model_id from llm.model_deployments d"
          + " join llm.provider_credentials c on c.id=d.credential_id"
          + " where d.state='ENABLED' and c.state='ACTIVE' and d.candidate_archived_at is null"
          + " and coalesce(d.capabilities->>'kind','chat')='chat'"
          + " and ((c.scope='GLOBAL' and c.organization_id=?) or (c.scope='COURSE' and c.course_cohort_id=?"
          + " and c.organization_id=?))"
          + " and (c.provider_key='gemini' or (c.provider_key='openai-compatible'"
          + " and c.public_configuration->>'baseUrl' like 'https://api.openai.com%'))"
          + " order by 1,d.model_id";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam plantilla JDBC */
  public CourseStudentKeyPolicyRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<Policy> find(UUID organizationId, UUID courseId) {
    List<PinnedModel> models = jdbc.query(
        "select provider,deployment_id,model_id from llm.course_student_key_model"
            + " where organization_id=? and course_cohort_id=? order by position",
        (rs, row) -> new PinnedModel(rs.getString("provider"), rs.getObject("deployment_id", UUID.class),
            rs.getString("model_id")), organizationId, courseId);
    return jdbc.query(
        "select practice_mode,assessment_mode,updated_by,updated_at from llm.course_student_key_policy"
            + " where organization_id=? and course_cohort_id=?",
        (rs, row) -> policy(rs, organizationId, courseId, models), organizationId, courseId).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public void save(Policy policy) {
    jdbc.update(
        "insert into llm.course_student_key_policy(organization_id,course_cohort_id,practice_mode,assessment_mode,"
            + "updated_by,updated_at) values(?,?,?,?,?,?) on conflict (organization_id,course_cohort_id)"
            + " do update set practice_mode=excluded.practice_mode,assessment_mode=excluded.assessment_mode,"
            + "updated_by=excluded.updated_by,updated_at=excluded.updated_at",
        policy.organizationId(), policy.courseId(), policy.practiceMode(), policy.assessmentMode(),
        policy.updatedBy(), Timestamp.from(policy.updatedAt()));
    jdbc.update("delete from llm.course_student_key_model where organization_id=? and course_cohort_id=?",
        policy.organizationId(), policy.courseId());
    short position = 0;
    for (PinnedModel model : policy.models()) {
      jdbc.update(
          "insert into llm.course_student_key_model(organization_id,course_cohort_id,provider,model_id,"
              + "deployment_id,position) values(?,?,?,?,?,?)",
          policy.organizationId(), policy.courseId(), model.provider(), model.modelId(), model.deploymentId(),
          position++);
    }
  }

  /** {@inheritDoc} */
  @Override
  public boolean delete(UUID organizationId, UUID courseId) {
    return jdbc.update("delete from llm.course_student_key_policy where organization_id=? and course_cohort_id=?",
        organizationId, courseId) > 0;
  }

  /** {@inheritDoc} */
  @Override
  public List<AvailableModel> availableModels(UUID organizationId, UUID courseId, List<String> admittedProviders) {
    return jdbc.query(AVAILABLE_SQL,
        (rs, row) -> new AvailableModel(rs.getString("provider"), rs.getObject("deployment_id", UUID.class),
            rs.getString("model_id"), rs.getString("model_id")),
        organizationId, courseId, organizationId).stream()
        .filter(model -> admittedProviders.contains(model.provider())).toList();
  }

  private static Policy policy(ResultSet rs, UUID organizationId, UUID courseId, List<PinnedModel> models)
      throws SQLException {
    return new Policy(organizationId, courseId, rs.getString("practice_mode"), rs.getString("assessment_mode"),
        models, rs.getObject("updated_by", UUID.class), rs.getTimestamp("updated_at").toInstant());
  }
}
