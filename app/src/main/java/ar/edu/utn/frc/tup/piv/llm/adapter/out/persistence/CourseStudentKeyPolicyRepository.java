package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Política de cada curso para la key del alumno y sus modelos fijados. */
@Repository
public class CourseStudentKeyPolicyRepository implements CourseStudentKeyPolicyPort {
  /** Columna del modelo. */
  private static final String MODEL_ID = "model_id";
  /** Despliegues activos de chat de keys globales de la organización o
   * del curso, y los del catálogo de Codex (sin credencial del sistema).
   * Un {@code openai-compatible} solo cuenta si apunta a OpenAI: otro
   * servicio con ese protocolo no puede recibir la key del alumno. */
  private static final String AVAILABLE_SQL =
      "select case when d.provider_key='chatgpt-codex' then 'chatgpt-codex'"
          + " when c.provider_key='gemini' then 'gemini' else 'openai' end provider,"
          + "d.id deployment_id,d.model_id from llm.model_deployments d"
          + " left join llm.provider_credentials c on c.id=d.credential_id"
          + " where d.state='ENABLED' and d.candidate_archived_at is null"
          + " and coalesce(d.capabilities->>'kind','chat')='chat'"
          + " and ((d.credential_id is not null and c.state='ACTIVE'"
          + "   and ((c.scope='GLOBAL' and c.organization_id=?) or (c.scope='COURSE' and c.course_cohort_id=?"
          + "   and c.organization_id=?)))"
          + "  or (d.provider_key='chatgpt-codex' and d.credential_id is null and d.organization_id=?))"
          + " and (d.provider_key='chatgpt-codex' or c.provider_key='gemini' or (c.provider_key='openai-compatible'"
          + " and c.public_configuration->>'baseUrl' like 'https://api.openai.com%'))"
          + " order by 1,d.model_id";

  /** Lo mismo, pero solo los habilitados por el ADMIN para BYOK, con sus dos marcas. */
  private static final String AVAILABLE_BY_FUNCTION_SQL =
      "select case when d.provider_key='chatgpt-codex' then 'chatgpt-codex'"
          + " when c.provider_key='gemini' then 'gemini' else 'openai' end provider,"
          + "d.id deployment_id,d.model_id,b.tutor_enabled,b.code_agent_enabled from llm.model_deployments d"
          + " left join llm.provider_credentials c on c.id=d.credential_id"
          + " join llm.byok_enabled_model b on b.deployment_id=d.id and b.organization_id=?"
          + " where d.state='ENABLED' and d.candidate_archived_at is null"
          + " and coalesce(d.capabilities->>'kind','chat')='chat'"
          + " and (d.credential_id is null or c.state='ACTIVE')"
          + " and ((d.credential_id is not null"
          + "   and ((c.scope='GLOBAL' and c.organization_id=?) or (c.scope='COURSE' and c.course_cohort_id=?"
          + "   and c.organization_id=?)))"
          + "  or (d.provider_key='chatgpt-codex' and d.credential_id is null and d.organization_id=?))"
          + " and (d.provider_key='chatgpt-codex' or c.provider_key='gemini' or (c.provider_key='openai-compatible'"
          + " and c.public_configuration->>'baseUrl' like 'https://api.openai.com%'))"
          + " order by 1,d.model_id,d.id";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam plantilla JDBC */
  public CourseStudentKeyPolicyRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<Policy> find(UUID organizationId, UUID courseId) {
    List<FunctionPin> pins = jdbc.query(
        "select provider,function,deployment_id,model_id from llm.course_student_key_model"
            + " where organization_id=? and course_cohort_id=? order by function,provider,position",
        (rs, row) -> new FunctionPin(rs.getString("provider"), rs.getString("function"),
            rs.getObject("deployment_id", UUID.class), rs.getString(MODEL_ID)), organizationId, courseId);
    List<PinnedModel> models = pins.stream().filter(pin -> CODE_AGENT.equals(pin.function()))
        .map(pin -> new PinnedModel(pin.provider(), pin.deploymentId(), pin.modelId())).toList();
    return jdbc.query(
        "select practice_mode,assessment_mode,updated_by,updated_at from llm.course_student_key_policy"
            + " where organization_id=? and course_cohort_id=?",
        (rs, row) -> policy(rs, organizationId, courseId, models, pins), organizationId, courseId).stream()
        .findFirst();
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
    java.util.Map<String, Short> positions = new java.util.HashMap<>();
    for (FunctionPin pin : policy.pins()) {
      String group = pin.function() + "|" + pin.provider();
      short position = positions.getOrDefault(group, (short) 0);
      positions.put(group, (short) (position + 1));
      jdbc.update(
          "insert into llm.course_student_key_model(organization_id,course_cohort_id,provider,function,model_id,"
              + "deployment_id,position) values(?,?,?,?,?,?,?)",
          policy.organizationId(), policy.courseId(), pin.provider(), pin.function(), pin.modelId(),
          pin.deploymentId(), position);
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
            rs.getString(MODEL_ID), rs.getString(MODEL_ID)),
        organizationId, courseId, organizationId, organizationId).stream()
        .filter(model -> admittedProviders.contains(model.provider())).toList();
  }

  /** {@inheritDoc} */
  @Override
  public List<FunctionModel> availableByFunction(UUID organizationId, UUID courseId,
      List<String> admittedProviders) {
    List<FunctionModel> models = new ArrayList<>();
    jdbc.query(AVAILABLE_BY_FUNCTION_SQL, rs -> {
      String provider = rs.getString("provider");
      if (admittedProviders.contains(provider)) {
        UUID deployment = rs.getObject("deployment_id", UUID.class);
        String model = rs.getString(MODEL_ID);
        if (rs.getBoolean("tutor_enabled")) {
          models.add(new FunctionModel(provider, TUTOR, deployment, model, model));
        }
        if (rs.getBoolean("code_agent_enabled")) {
          models.add(new FunctionModel(provider, CODE_AGENT, deployment, model, model));
        }
      }
    }, organizationId, organizationId, courseId, organizationId, organizationId);
    return models;
  }

  private static Policy policy(ResultSet rs, UUID organizationId, UUID courseId, List<PinnedModel> models,
      List<FunctionPin> pins) throws SQLException {
    return new Policy(organizationId, courseId, rs.getString("practice_mode"), rs.getString("assessment_mode"),
        models, rs.getObject("updated_by", UUID.class), rs.getTimestamp("updated_at").toInstant(), pins);
  }
}
