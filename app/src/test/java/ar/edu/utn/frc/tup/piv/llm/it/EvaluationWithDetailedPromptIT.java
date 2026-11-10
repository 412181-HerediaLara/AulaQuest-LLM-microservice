package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import com.fasterxml.jackson.databind.node.ArrayNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** La evaluación real usa el prompt detallado aprobado de la versión publicada
 * (V172) o, sin él, el del docente, como la calibración; lo persiste en el
 * prompt efectivo con su hash. Solo si la calibración vigente se hizo con esas
 * instrucciones (V217): una anterior a ese cambio sigue corrigiendo sin ellas.
 * Sin ninguno, no cambia. */
@TestPropertySource(properties = {
    "llm.evaluation.rubric-from-calibration.enabled=true",
    "llm.evaluation.detailed-prompt.enabled=true",
    "llm.evaluation.detailed-prompt.poll-delay-ms=3600000"})
class EvaluationWithDetailedPromptIT extends AbstractIntegrationIT {

  private static final String APPROVED = "Priorizá que el alumno explique por qué elige cada estructura";

  @Autowired private AttemptEvaluationService evaluation;
  @Autowired private PlatformTransactionManager transactionManager;

  private UUID originalRubricId;

  @BeforeEach
  void keepRubric() {
    originalRubricId = (UUID) ReflectionTestUtils.getField(evaluation, "rubricVersionId");
    // La rúbrica del docente es modular; ese flag está apagado por defecto.
    ReflectionTestUtils.setField(evaluation, "modularRubricsEnabled", true);
  }

  @AfterEach
  void restoreRubric() {
    ReflectionTestUtils.setField(evaluation, "rubricVersionId", originalRubricId);
    ReflectionTestUtils.setField(evaluation, "modularRubricsEnabled", false);
  }

  @Test
  void theApprovedPromptOfThePublishedVersionIsSentAndPersisted() throws Exception {
    UUID course = UUID.randomUUID();
    ownCourse(course);
    UUID version = draftRubric(course);
    mvc.perform(asHumanTeacher(put("/api/llm/courses/" + course + "/rubrics/" + version + "/detailed-prompt"),
            course).content("{\"detailed_prompt\":\"" + APPROVED + "\"}"))
        .andExpect(status().isOk());
    jdbc.update("update llm.rubric_version_v2 set state = 'PUBLISHED', published_at = now() where id = ?", version);
    calibrate(version, course, true);

    Map<String, Object> stored = evaluate(version, course);

    String prompt = (String) stored.get("effective_prompt");
    assertThat(prompt).contains("\nINSTRUCCIONES DOCENTE:\n" + APPROVED + "\n");
    assertThat(stored.get("prompt_version")).isEqualTo(sha256(prompt));
    assertThat(stored.get("rubric_version_id")).isEqualTo(version);
  }

  @Test
  void aVersionWithoutApprovedPromptIsGradedWithTheTeacherPromptLikeCalibration() {
    UUID course = UUID.randomUUID();
    ownCourse(course);
    UUID version = draftRubric(course);
    jdbc.update("update llm.rubric_version_v2 set state = 'PUBLISHED', published_at = now() where id = ?", version);
    calibrate(version, course, true);

    Map<String, Object> stored = evaluate(version, course);

    // Sin prompt aprobado entra el del docente, como en la calibración.
    assertThat((String) stored.get("effective_prompt"))
        .contains("\nINSTRUCCIONES DOCENTE:\nprompt crudo\n")
        .contains("\"justification\"");
  }

  @Test
  void aCalibrationMadeBeforeTheTeacherPromptWasSentKeepsGradingWithoutIt() {
    UUID course = UUID.randomUUID();
    ownCourse(course);
    UUID version = draftRubric(course);
    jdbc.update("update llm.rubric_version_v2 set state = 'PUBLISHED', published_at = now() where id = ?", version);
    // Corrida anterior a V217: no vio las instrucciones docentes, así que no se agregan al corregir.
    calibrate(version, course, false);

    Map<String, Object> stored = evaluate(version, course);

    assertThat((String) stored.get("effective_prompt"))
        .doesNotContain("INSTRUCCIONES DOCENTE", "prompt crudo")
        .contains("\"justification\"");
    assertThat(stored.get("rubric_version_id")).isEqualTo(version);
  }

  @Test
  void aVersionWithoutAnyTeacherPromptKeepsTheSystemPromptAsToday() {
    UUID course = UUID.randomUUID();
    ownCourse(course);
    UUID version = draftRubric(course, "");
    jdbc.update("update llm.rubric_version_v2 set state = 'PUBLISHED', published_at = now() where id = ?", version);
    calibrate(version, course, true);

    Map<String, Object> stored = evaluate(version, course);

    assertThat((String) stored.get("effective_prompt"))
        .doesNotContain("INSTRUCCIONES DOCENTE")
        .contains("\"justification\"");
  }

  private UUID draftRubric(UUID course) {
    return draftRubric(course, "prompt crudo");
  }

  private UUID draftRubric(UUID course, String userPrompt) {
    UUID family = UUID.randomUUID();
    UUID version = UUID.randomUUID();
    jdbc.update("insert into llm.rubric_families (id, scope, course_id, next_version, created_by_user_id, organization_id)"
        + " values (?, 'COURSE', ?, 2, ?, 'a0000000-0000-4000-8000-000000000001')", family, course, TEACHER);
    jdbc.update("insert into llm.rubric_version_v2 (id, family_id, version_no, name, rubric_kind, user_prompt,"
        + " created_by_user_id) values (?, ?, 1, 'Rúbrica', 'MODULAR_CUSTOM', ?, ?)",
        version, family, userPrompt, TEACHER);
    jdbc.update("insert into llm.rubric_custom_dimensions (rubric_version_id, dimension_key, label, criterion,"
        + " weight, anchors) values (?, 'design', 'Diseño', 'criterio de diseño', 60, '{}'::jsonb),"
        + " (?, 'tests', 'Testing', 'criterio de testing', 40, '{}'::jsonb)", version, version);
    return version;
  }

  /** Deja la versión como calibración vigente del curso, aprobada, con o sin la marca
   * de haberse calibrado con las instrucciones docentes (V217). */
  private void calibrate(UUID version, UUID course, boolean withTeacherPrompt) {
    UUID goldenFamily = UUID.randomUUID();
    UUID golden = UUID.randomUUID();
    jdbc.update("insert into llm.golden_set_families (id, scope, course_id, name, created_by_user_id, organization_id)"
        + " values (?, 'COURSE', ?, ?, ?, 'a0000000-0000-4000-8000-000000000001')", goldenFamily, course, "GF-" + goldenFamily, TEACHER);
    jdbc.update("insert into llm.golden_set_versions (id, family_id, version_no, state, created_by_user_id,"
        + " published_at) values (?, ?, 1, 'PUBLISHED', ?, now())", golden, goldenFamily, TEACHER);
    UUID run = UUID.randomUUID();
    jdbc.update("insert into llm.calibration_runs (id, course_id, rubric_version_id, golden_set_version_id,"
        + " model_deployment_id, state, reason, created_by_user_id, finished_at, teacher_prompt_calibrated)"
        + " values (?, ?, ?, ?, ?, 'PASSED', 'MANUAL', ?, now(), ?)",
        run, course, version, golden, fakeDeployment("evaluator"), TEACHER, withTeacherPrompt);
    jdbc.update("insert into llm.active_calibrations (course_id, calibration_run_id, activated_by_user_id)"
        + " values (?, ?, ?)", course, run, TEACHER);
  }

  private Map<String, Object> evaluate(UUID version, UUID course) {
    ReflectionTestUtils.setField(evaluation, "rubricVersionId", version);
    ArrayNode transcript = json.createArrayNode();
    transcript.addObject().put("role", "user").put("content", "cómo recorro un árbol");
    var attempt = new ClosedAttempt(UUID.randomUUID(), course, UUID.randomUUID(), UUID.randomUUID(), transcript);
    evaluation.evaluate(attempt);
    return jdbc.queryForMap("select rubric_version_id, prompt_version, effective_prompt"
        + " from llm.published_evaluations where attempt_id = ?", attempt.attemptId());
  }

  private static String sha256(String text) throws Exception {
    return HexFormat.of().formatHex(
        MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
  }
}
