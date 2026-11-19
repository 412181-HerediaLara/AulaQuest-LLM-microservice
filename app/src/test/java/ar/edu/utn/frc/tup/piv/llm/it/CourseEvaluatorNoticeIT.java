package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseEvaluatorNoticeRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseModelAssignmentRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort.Assignment;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The evaluator change notice against real SQL: reset, pending own evaluator and refreshed offer. */
class CourseEvaluatorNoticeIT extends AbstractIntegrationIT {
  private static final String EVALUATOR = "evaluator";
  private static final String PENDING = "PENDING_CALIBRATION";

  @Autowired CourseEvaluatorNoticeRepository notices;
  @Autowired CourseModelAssignmentRepository courses;
  @Autowired FunctionModelConfigRepository configs;

  private final UUID admin = UUID.randomUUID();

  @Test
  void resettingACourseClosesItsNoticeSoTheNextGlobalChangeStillReplacesTheEvaluator() {
    UUID a = deployment();
    UUID b = deployment();
    UUID c = deployment();
    UUID course = usingAi();
    notices.pinAndNotify(a, b, admin);
    assertThat(notices.pending(course)).isPresent();

    courses.delete(course, EVALUATOR);

    assertThat(notices.pending(course)).isEmpty();
    assertThat(notices.pinAndNotify(b, c, admin)).isPositive();
    var notice = notices.pending(course).orElseThrow();
    assertThat(notice.kept().id()).isEqualTo(b);
    assertThat(notice.offered().id()).isEqualTo(c);
  }

  @Test
  void aStrayPendingNoticeIsRefreshedInsteadOfBreakingTheGlobalReplacement() {
    UUID a = deployment();
    UUID b = deployment();
    UUID course = usingAi();
    jdbc.update("insert into llm.course_evaluator_change_notices"
        + " (course_cohort_id, kept_deployment_id, offered_deployment_id) values (?, ?, ?)", course, b, a);

    notices.pinAndNotify(a, b, admin);

    assertThat(jdbc.queryForObject("select count(*) from llm.course_evaluator_change_notices"
        + " where course_cohort_id = ? and resolved_at is null", Integer.class, course)).isEqualTo(1);
    assertThat(notices.pending(course).orElseThrow().kept().id()).isEqualTo(a);
  }

  @Test
  void aPendingOwnEvaluatorKeepsTheGlobalOneItStillGradesWithAndIsNotOverwritten() {
    UUID a = deployment();
    UUID b = deployment();
    UUID x = deployment();
    UUID course = usingAi();
    courses.replace(course, EVALUATOR, new Assignment(x, List.of(), PENDING), admin);
    // Without a previous one the course falls back to the global evaluator at runtime.
    assertThat(configs.find(ModelFunction.EVALUATOR, course).map(c -> c.modelDeploymentId())).isNotEqualTo(java.util.Optional.of(x));

    notices.pinAndNotify(a, b, admin);

    var row = jdbc.queryForMap("select model_deployment_id, previous_model_deployment_id, activation_state"
        + " from llm.course_function_model_config where course_cohort_id = ? and function = ?", course, EVALUATOR);
    assertThat(row.get("model_deployment_id")).isEqualTo(x);
    assertThat(row.get("previous_model_deployment_id")).isEqualTo(a);
    assertThat(row.get("activation_state")).isEqualTo(PENDING);
    // The course keeps grading with A even though the global moves on.
    assertThat(configs.find(ModelFunction.EVALUATOR, course).orElseThrow().modelDeploymentId()).isEqualTo(a);
  }

  @Test
  void aDecisionOverAnOfferTheAdminRefreshedFindsNoRowToClose() {
    UUID a = deployment();
    UUID b = deployment();
    UUID c = deployment();
    UUID course = usingAi();
    notices.pinAndNotify(a, b, admin);
    var read = notices.pending(course).orElseThrow();

    notices.pinAndNotify(a, c, admin);

    assertThat(notices.resolve(read, "SWITCH", admin)).isFalse();
    var refreshed = notices.pending(course).orElseThrow();
    assertThat(refreshed.id()).isEqualTo(read.id());
    assertThat(refreshed.offered().id()).isEqualTo(c);
    assertThat(notices.resolve(refreshed, "SWITCH", admin)).isTrue();
    assertThat(notices.pending(course)).isEmpty();
  }

  @Test
  void archivingTheCandidateACourseIsPinnedToOffersItTheGlobalEvaluator() {
    UUID archived = deployment();
    UUID other = deployment();
    UUID pinned = usingAi();
    UUID calibrating = usingAi();
    UUID elsewhere = usingAi();
    courses.replace(pinned, EVALUATOR, new Assignment(archived, List.of(), "ACTIVE"), admin);
    courses.replace(calibrating, EVALUATOR, new Assignment(archived, List.of(), PENDING), admin);
    courses.replace(elsewhere, EVALUATOR, new Assignment(other, List.of(), "ACTIVE"), admin);

    assertThat(notices.notifyCoursesPinnedTo(archived, admin)).isEqualTo(1);

    var notice = notices.pending(pinned).orElseThrow();
    assertThat(notice.kept().id()).isEqualTo(archived);
    assertThat(notice.offered().id()).isEqualTo(globalEvaluator());
    // El que todavía calibra el suyo ya evalúa con el global; el fijado en otro modelo no cambió.
    assertThat(notices.pending(calibrating)).isEmpty();
    assertThat(notices.pending(elsewhere)).isEmpty();
    // Archivar dos veces no abre un segundo aviso.
    assertThat(notices.notifyCoursesPinnedTo(archived, admin)).isEqualTo(1);
    assertThat(jdbc.queryForObject("select count(*) from llm.course_evaluator_change_notices"
        + " where course_cohort_id = ? and resolved_at is null", Integer.class, pinned)).isEqualTo(1);
  }

  @Test
  void aCourseAlreadyOnTheGlobalEvaluatorGetsNoNoticeWhenItIsArchived() {
    UUID course = usingAi();
    courses.replace(course, EVALUATOR, new Assignment(globalEvaluator(), List.of(), "ACTIVE"), admin);

    assertThat(notices.notifyCoursesPinnedTo(globalEvaluator(), admin)).isZero();
    assertThat(notices.pending(course)).isEmpty();
  }

  private UUID globalEvaluator() {
    return jdbc.queryForObject("select model_deployment_id from llm.function_model_config"
        + " where function = 'evaluator' and organization_id = ?", UUID.class, TestOrganization.ID);
  }

  private UUID usingAi() {
    UUID course = UUID.randomUUID();
    ownCourse(course);
    jdbc.update(
        "INSERT INTO llm.published_evaluations (id, attempt_id, course_cohort_id, learner_id,"
            + " rubric_version_id, rubric_kind, provider, model_version_id, prompt_version,"
            + " policy_version, evaluated_content_hash, score, confidence, effective_prompt,"
            + " request_id, traceparent, organization_id) VALUES (?, ?, ?, ?,"
            + " '10000000-0000-0000-0000-000000000002'::uuid, 'MODULAR_CUSTOM', 'fake',"
            + " 'fake-evaluator-v1', 'p-1', 'pol-1', ?, 80, 0.90, 'prompt', 'req-1', 'tp-1',"
            + " 'a0000000-0000-4000-8000-000000000001'::uuid)",
        UUID.randomUUID(), UUID.randomUUID(), course, UUID.randomUUID(), "a".repeat(64));
    return course;
  }

  private UUID deployment() {
    UUID adapter = UUID.randomUUID();
    UUID id = UUID.randomUUID();
    jdbc.update("insert into llm.model_adapters (id, provider, created_by_user_id) values (?, ?, ?)",
        adapter, "notice-" + adapter, TEACHER);
    jdbc.update("insert into llm.model_deployments (id, adapter_id, model_id, model_version, provider_key)"
        + " values (?, ?, 'notice-model', 'v1', 'fake')", id, adapter);
    return id;
  }
}
