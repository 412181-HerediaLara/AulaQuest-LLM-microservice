package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.application.port.in.SkillManagementUseCase;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseCalibrationPermissionPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationActivationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluatorSkillDirectives;
import ar.edu.utn.frc.tup.piv.llm.application.skill.CalibrationSkillProfileSnapshotService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** Las skills de una calibración y la versión que gobierna la evaluación, contra
 * Postgres real: la foto guarda las versiones elegidas, la vigente sigue
 * gobernando aunque haya versiones nuevas (con aviso, sin expirar), y activar
 * una corrida nueva cambia lo que usa la evaluación. */
class CalibrationSkillGovernanceIT extends AbstractIntegrationIT {

  /** Encabezado de la respuesta de cambios que exigen recalibrar. */
  private static final String RECALIBRATION_HEADER = "X-Recalibration-Required";

  @Autowired private CalibrationSkillProfileSnapshotService snapshots;
  @Autowired private CalibrationActivationService activation;
  @Autowired private EvaluatorSkillDirectives directives;
  @Autowired private SkillManagementUseCase management;
  @Autowired private ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationRunService runs;
  @Autowired private ar.edu.utn.frc.tup.piv.llm.application.service.CourseEvaluationStatusService status;

  @MockitoBean CourseMembershipPort memberships;
  @MockitoBean CourseCalibrationPermissionPort calibrationPermissions;

  @BeforeEach
  void teacherMayEditDrafts() {
    when(memberships.membership(any(), any(), any()))
        .thenReturn(new CourseMembershipPort.Membership("TEACHER", "ACTIVE", true, true));
    when(calibrationPermissions.permissionOf(any())).thenReturn(CalibrationPermission.ALLOWED);
  }

  @Test
  void draftSkillSelectionByKeyAndByVersionIsStoredAndAStaleRevisionConflicts() throws Exception {
    UUID course = UUID.randomUUID();
    ownCourse(course);
    UUID draftId = createDraft(course);
    SkillManagementUseCase.Result skill = seedSkill(course, "# Uno\nPrimera versión.");

    putDraftSkills(course, draftId, 0, "[{\"skill_key\":\"" + skill.skillKey() + "\"}]")
        .andExpect(status().isOk());
    assertThat(selectedVersions(draftId)).containsExactly(skill.skillVersionId());

    putDraftSkills(course, draftId, 0, "[{\"skill_version_id\":\"" + skill.skillVersionId() + "\"}]")
        .andExpect(status().isConflict());
    putDraftSkills(course, draftId, 1, "[{\"skill_version_id\":\"" + skill.skillVersionId() + "\"}]")
        .andExpect(status().isOk());
    assertThat(selectedVersions(draftId)).containsExactly(skill.skillVersionId());
  }

  @Test
  void theSnapshotOfACalibrationKeepsTheSelectedVersionEvenWhenANewerOneExists() {
    UUID course = UUID.randomUUID();
    ownCourse(course);
    SkillManagementUseCase.Result v1 = seedSkill(course, "# Versión uno");
    management.createVersion(new SkillManagementUseCase.CreateVersionCommand(
        v1.skillKey(), "# Versión dos", null, TEACHER, course));
    Seeded run = seedRun(course);

    bindSnapshot(run, List.of(v1.skillVersionId()));

    assertThat(snapshotVersionsOf(run.runId())).containsExactly(v1.skillVersionId());
  }

  @Test
  void theActiveCalibrationGovernsTheEvaluationWithItsSnapshotAndAPublishedVersionOnlyWarns() {
    UUID course = UUID.randomUUID();
    ownCourse(course);
    SkillManagementUseCase.Result v1 = seedSkill(course, "# Instrucción uno");
    attach(course, v1.skillVersionId());
    Seeded run = seedRun(course);
    bindSnapshot(run, List.of(v1.skillVersionId()));
    assertThat(activation.activateIfCurrent(course, run.runId())).isTrue();

    SkillManagementUseCase.Result v2 = management.createVersion(
        new SkillManagementUseCase.CreateVersionCommand(
            v1.skillKey(), "# Instrucción dos", null, TEACHER, course));

    // Publicar una versión nueva avisa, y la vigente sigue activa sin expirar.
    assertThat(v2.recalibrationRequired()).isTrue();
    assertThat(stateOf(run.runId())).isEqualTo("PASSED");
    assertThat(expirationReasonOf(run.runId())).isNull();

    // Los adjuntos cambian a la versión nueva sin recalibrar: la evaluación sigue la foto.
    detachAll(course);
    attach(course, v2.skillVersionId());
    String section = directives.resolve(course).section();
    assertThat(section).contains("Instrucción uno").doesNotContain("Instrucción dos");
  }

  @Test
  void recalibratingWithTheNewVersionAndActivatingChangesWhatTheEvaluationUses() {
    UUID course = UUID.randomUUID();
    ownCourse(course);
    SkillManagementUseCase.Result v1 = seedSkill(course, "# Instrucción uno");
    attach(course, v1.skillVersionId());
    Seeded first = seedRun(course);
    bindSnapshot(first, List.of(v1.skillVersionId()));
    assertThat(activation.activateIfCurrent(course, first.runId())).isTrue();
    SkillManagementUseCase.Result v2 = management.createVersion(
        new SkillManagementUseCase.CreateVersionCommand(
            v1.skillKey(), "# Instrucción dos", null, TEACHER, course));
    detachAll(course);
    attach(course, v2.skillVersionId());

    Seeded second = seedRun(course);
    bindSnapshot(second, List.of(v2.skillVersionId()));
    assertThat(activation.activateIfCurrent(course, second.runId())).isTrue();

    String section = directives.resolve(course).section();
    assertThat(section).contains("Instrucción dos").doesNotContain("Instrucción uno");
  }

  @Test
  void theGoverningRunIsMarkedOutdatedWhenTheCoursesSkillsChangeAndItKeepsItsState() {
    UUID course = UUID.randomUUID();
    ownCourse(course);
    SkillManagementUseCase.Result v1 = seedSkill(course, "# Instrucción uno");
    attach(course, v1.skillVersionId());
    Seeded run = seedRun(course);
    bindSnapshot(run, List.of(v1.skillVersionId()));
    assertThat(activation.activateIfCurrent(course, run.runId())).isTrue();

    // Con las mismas skills que la foto, la vigente no figura como desactualizada.
    assertThat(runs.get(course, run.runId()).skillsOutdated()).isNull();
    var activeBefore = status.activeCalibration(course).orElseThrow();
    assertThat(status.skillsOutdated(activeBefore)).isFalse();

    SkillManagementUseCase.Result v2 = management.createVersion(
        new SkillManagementUseCase.CreateVersionCommand(
            v1.skillKey(), "# Instrucción dos", null, TEACHER, course));
    detachAll(course);
    attach(course, v2.skillVersionId());

    // Cambió el conjunto: se marca, se ve en la lectura y en el listado, y no expira.
    assertThat(runs.get(course, run.runId()).skillsOutdated()).isTrue();
    assertThat(status.skillsOutdated(status.activeCalibration(course).orElseThrow())).isTrue();
    assertThat(runs.list(course)).filteredOn(r -> r.id().equals(run.runId()))
        .singleElement().extracting(r -> r.skillsOutdated()).isEqualTo(true);
    assertThat(stateOf(run.runId())).isEqualTo("PASSED");
    assertThat(expirationReasonOf(run.runId())).isNull();
  }

  @Test
  void aPassedRunThatDoesNotGovernTheCourseIsNeverMarkedOutdated() {
    UUID course = UUID.randomUUID();
    ownCourse(course);
    SkillManagementUseCase.Result v1 = seedSkill(course, "# Instrucción uno");
    Seeded run = seedRun(course);
    bindSnapshot(run, List.of(v1.skillVersionId()));

    // No está activada: los adjuntos del curso no son de su incumbencia.
    attach(course, v1.skillVersionId());
    detachAll(course);

    assertThat(runs.get(course, run.runId()).skillsOutdated()).isNull();
  }

  /** Crea un borrador vía HTTP y devuelve su id. */
  private UUID createDraft(UUID course) throws Exception {
    JsonNode draft = body(mvc.perform(asHumanTeacher(
            post("/api/llm/courses/" + course + "/calibration-drafts"), course)
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .header("X-Request-Id", UUID.randomUUID().toString())
            .content("{\"baseline\":\"{}\",\"selection\":{\"rubric_version_id\":\"%s\","
                .formatted(UUID.randomUUID())
                + "\"golden_set_version_id\":\"%s\"}}".formatted(UUID.randomUUID())))
        .andExpect(status().isCreated()));
    return UUID.fromString(draft.path("draft_id").asText());
  }

  private org.springframework.test.web.servlet.ResultActions putDraftSkills(
      UUID course, UUID draftId, long revision, String skills) throws Exception {
    return mvc.perform(asHumanTeacher(
            put("/api/llm/courses/" + course + "/calibration-drafts/" + draftId + "/skills"),
            course)
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .header("X-Request-Id", UUID.randomUUID().toString())
            .content("{\"revision\":" + revision + ",\"skills\":" + skills + "}"));
  }

  /** Crea una skill privada del curso con su primera versión. */
  private SkillManagementUseCase.Result seedSkill(UUID course, String markdown) {
    return management.create(new SkillManagementUseCase.CreateCommand(
        "gov-" + UUID.randomUUID().toString().substring(0, 8), "Gobierno", "Skill de prueba",
        "PRIVATE", markdown, TEACHER, course));
  }

  private List<UUID> selectedVersions(UUID draftId) {
    return jdbc.queryForList(
        "select skill_version_id from llm.calibration_draft_skills where draft_id = ?"
            + " order by execution_order", UUID.class, draftId);
  }

  private List<UUID> snapshotVersionsOf(UUID runId) {
    return jdbc.queryForList(
        "select skill_version_id from llm.calibration_skill_snapshots"
            + " where calibration_run_id = ? order by execution_order, snapshot_id",
        UUID.class, runId);
  }

  private void attach(UUID course, UUID skillVersionId) {
    jdbc.update("insert into llm.evaluator_skill_attachments (course_id, challenge_id,"
        + " skill_version_id, is_active, execution_order, attached_at)"
        + " values (?, null, ?, true, 0, now())", course, skillVersionId);
  }

  private void detachAll(UUID course) {
    jdbc.update("update llm.evaluator_skill_attachments set is_active = false, detached_at = now()"
        + " where course_id = ? and challenge_id is null and is_active = true", course);
  }

  /** Captura la foto de la corrida con esas versiones y la enlaza a ella. */
  private void bindSnapshot(Seeded run, List<UUID> versions) {
    UUID snapshotId = snapshots.capture(new CalibrationSkillProfileSnapshotService.CaptureCommand(
        run.runId(), run.courseId(), null, run.deploymentId(), run.rubricId(), run.goldenId(),
        versions, "req-" + run.runId(), "trace"));
    jdbc.update("update llm.calibration_runs set profile_snapshot_id = ? where id = ?",
        snapshotId, run.runId());
  }

  private String stateOf(UUID runId) {
    return jdbc.queryForObject(
        "select state::text from llm.calibration_runs where id = ?", String.class, runId);
  }

  private String expirationReasonOf(UUID runId) {
    return jdbc.queryForObject(
        "select expiration_reason from llm.calibration_runs where id = ?", String.class, runId);
  }

  /** Corrida PASSED del curso con sus piezas, para capturar foto y activar. */
  record Seeded(UUID courseId, UUID runId, UUID deploymentId, UUID rubricId, UUID goldenId) { }

  private Seeded seedRun(UUID courseId) {
    UUID adapterId = UUID.randomUUID();
    UUID depId = UUID.randomUUID();
    UUID rubricFamilyId = UUID.randomUUID();
    UUID rubricId = UUID.randomUUID();
    UUID goldenFamilyId = UUID.randomUUID();
    UUID goldenId = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    jdbc.update(
        "insert into llm.model_adapters (id, provider, created_by_user_id) values (?,?,?)",
        adapterId, "gov-" + adapterId, TEACHER);
    jdbc.update(
        "insert into llm.model_deployments (id, adapter_id, model_id, model_version,"
            + " provider_key) values (?, ?, 'gov-model', 'v1', 'fake')",
        depId, adapterId);
    jdbc.update(
        "insert into llm.rubric_families (id, scope, name, created_by_user_id, organization_id)"
            + " values (?, 'PLATFORM', ?, ?, 'a0000000-0000-4000-8000-000000000001')",
        rubricFamilyId, "gov-rubric-" + rubricFamilyId, TEACHER);
    jdbc.update(
        "insert into llm.rubric_version_v2 (id, family_id, version_no, state,"
            + " created_by_user_id, name, published_at) values (?,?,1,'PUBLISHED',?,?,now())",
        rubricId, rubricFamilyId, TEACHER, "Gobierno rubric");
    jdbc.update(
        "insert into llm.golden_set_families (id, scope, name, next_version, created_by_user_id, organization_id)"
            + " values (?, 'PLATFORM', ?, 1, ?, 'a0000000-0000-4000-8000-000000000001')",
        goldenFamilyId, "gov-golden-" + goldenFamilyId, TEACHER);
    jdbc.update(
        "insert into llm.golden_set_versions (id, family_id, version_no, state,"
            + " created_by_user_id, published_at) values (?,?,1,'PUBLISHED',?,now())",
        goldenId, goldenFamilyId, TEACHER);
    jdbc.update(
        "insert into llm.calibration_runs (id, course_id, rubric_version_id,"
            + " golden_set_version_id, model_deployment_id, state, reason, created_by_user_id,"
            + " finished_at) values (?,?,?,?,?,'PASSED','MANUAL',?,now())",
        runId, courseId, rubricId, goldenId, depId, TEACHER);
    return new Seeded(courseId, runId, depId, rubricId, goldenId);
  }
}
