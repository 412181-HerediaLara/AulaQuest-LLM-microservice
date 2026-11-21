package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.ByokProviderId;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.RetentionClass;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Collection;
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
  /** Despliegues activos de chat de keys globales de la organización o del
   * curso, de cualquier adaptador que el servicio sabe invocar, y los del
   * catálogo de Codex (sin credencial del sistema). El proveedor público se
   * deriva en Java ({@code ByokProviderId}) del adaptador y de la URL del
   * despliegue. */
  private static final String AVAILABLE_SQL =
      "select coalesce(c.provider_key,d.provider_key) provider_key,coalesce(c.public_configuration->>'baseUrl',p.base_url) base_url,"
          + "d.id deployment_id,d.model_id from llm.model_deployments d"
          + " left join llm.provider_credentials c on c.id=d.credential_id"
          + " left join llm.byok_provider p on p.id=d.byok_provider_id and p.removed_at is null"
          + " where d.state='ENABLED' and d.candidate_archived_at is null"
          + " and coalesce(d.capabilities->>'kind','chat')='chat'"
          + " and ((d.credential_id is not null and c.state='ACTIVE'"
          + "   and ((c.scope='GLOBAL' and c.organization_id=?) or (c.scope='COURSE' and c.course_cohort_id=?"
          + "   and c.organization_id=?))"
          + "   and c.provider_key in ('openai-compatible','gemini','anthropic'))"
          + "  or (d.provider_key='chatgpt-codex' and d.credential_id is null and d.organization_id=?)"
          // Catálogo sin credencial: de la organización o de este curso.
          + "  or (p.id is not null and d.organization_id=? and (d.byok_course_cohort_id is null"
          + "   or d.byok_course_cohort_id=?)))"
          + " order by 1,2,d.model_id,d.id";

  /** Lo mismo, pero solo los habilitados por el ADMIN para BYOK, con sus dos
   * marcas, su retención y su aceptación. */
  private static final String AVAILABLE_BY_FUNCTION_SQL =
      "select coalesce(c.provider_key,d.provider_key) provider_key,coalesce(c.public_configuration->>'baseUrl',p.base_url) base_url,"
          + "d.id deployment_id,d.model_id,"
          + "b.tutor_enabled,b.code_agent_enabled,b.retention_class,b.accepted_for_assisted_levels"
          + " from llm.model_deployments d"
          + " left join llm.provider_credentials c on c.id=d.credential_id"
          + " left join llm.byok_provider p on p.id=d.byok_provider_id and p.removed_at is null"
          + " join llm.byok_enabled_model b on b.deployment_id=d.id and b.organization_id=?"
          + " where d.state='ENABLED' and d.candidate_archived_at is null"
          + " and coalesce(d.capabilities->>'kind','chat')='chat'"
          + " and (d.credential_id is null or c.state='ACTIVE')"
          + " and ((d.credential_id is not null"
          + "   and ((c.scope='GLOBAL' and c.organization_id=?) or (c.scope='COURSE' and c.course_cohort_id=?"
          + "   and c.organization_id=?))"
          + "   and c.provider_key in ('openai-compatible','gemini','anthropic'))"
          + "  or (d.provider_key='chatgpt-codex' and d.credential_id is null and d.organization_id=?)"
          // Catálogo sin credencial: de la organización o de este curso.
          + "  or (p.id is not null and d.organization_id=? and (d.byok_course_cohort_id is null"
          + "   or d.byok_course_cohort_id=?)))"
          + " order by 1,2,d.model_id,d.id";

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
            + " where organization_id=? and course_cohort_id=? order by position",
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
    short position = 0;
    for (FunctionPin pin : policy.pins()) {
      jdbc.update(
          "insert into llm.course_student_key_model(organization_id,course_cohort_id,provider,function,model_id,"
              + "deployment_id,position) values(?,?,?,?,?,?,?)",
          policy.organizationId(), policy.courseId(), pin.provider(), pin.function(), pin.modelId(),
          pin.deploymentId(), position++);
    }
  }

  /** {@inheritDoc} */
  @Override
  public void unpin(UUID organizationId, UUID courseId, Collection<UUID> deploymentIds) {
    for (UUID id : deploymentIds) {
      jdbc.update("delete from llm.course_student_key_model where organization_id=? and course_cohort_id=?"
          + " and deployment_id=?", organizationId, courseId, id);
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
    return jdbc.query(AVAILABLE_SQL, (rs, row) -> available(rs),
        organizationId, courseId, organizationId, organizationId, organizationId, courseId).stream()
        .filter(model -> model != null && admittedProviders.contains(model.provider())).toList();
  }

  /** {@inheritDoc} */
  @Override
  public List<FunctionModel> availableByFunction(UUID organizationId, UUID courseId,
      List<String> admittedProviders) {
    List<FunctionModel> models = new ArrayList<>();
    jdbc.query(AVAILABLE_BY_FUNCTION_SQL, rs -> {
      String providerKey = rs.getString("provider_key");
      String baseUrl = baseUrlOf(providerKey, rs.getString("base_url"));
      String provider = ByokProviderId.of(providerKey, baseUrl);
      if (provider != null && admittedProviders.contains(provider)) {
        UUID deployment = rs.getObject("deployment_id", UUID.class);
        String model = rs.getString(MODEL_ID);
        String label = ByokProviderId.label(providerKey, baseUrl);
        RetentionClass declared = RetentionClass.parse(rs.getString("retention_class"));
        RetentionClass retention = declared != null ? declared : RetentionClass.defaultFor(providerKey, baseUrl);
        boolean accepted = rs.getBoolean("accepted_for_assisted_levels");
        if (rs.getBoolean("tutor_enabled")) {
          models.add(new FunctionModel(provider, TUTOR, deployment, model, model, label, retention, accepted));
        }
        if (rs.getBoolean("code_agent_enabled")) {
          models.add(new FunctionModel(provider, CODE_AGENT, deployment, model, model, label, retention, accepted));
        }
      }
    }, organizationId, organizationId, courseId, organizationId, organizationId, organizationId, courseId);
    return models;
  }

  private static AvailableModel available(ResultSet rs) throws SQLException {
    String providerKey = rs.getString("provider_key");
    String baseUrl = baseUrlOf(providerKey, rs.getString("base_url"));
    String provider = ByokProviderId.of(providerKey, baseUrl);
    if (provider == null) {
      return null;
    }
    String model = rs.getString(MODEL_ID);
    return new AvailableModel(provider, rs.getObject("deployment_id", UUID.class), model, model,
        ByokProviderId.label(providerKey, baseUrl));
  }

  // Misma URL que ve el alumno al guardar su key (véase ByokModelRepository).
  private static String baseUrlOf(String providerKey, String configured) {
    if (!ByokProviderId.OPENAI_COMPATIBLE.equals(providerKey) || configured == null || configured.isBlank()) {
      return null;
    }
    return configured.trim().replaceFirst("/+$", "");
  }

  private static Policy policy(ResultSet rs, UUID organizationId, UUID courseId, List<PinnedModel> models,
      List<FunctionPin> pins) throws SQLException {
    return new Policy(organizationId, courseId, rs.getString("practice_mode"), rs.getString("assessment_mode"),
        models, rs.getObject("updated_by", UUID.class), rs.getTimestamp("updated_at").toInstant(), pins);
  }
}
