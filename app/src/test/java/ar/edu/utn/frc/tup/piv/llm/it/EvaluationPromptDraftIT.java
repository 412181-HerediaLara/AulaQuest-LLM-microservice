package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseCalibrationPermissionPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.AuthoringJobRunner;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.provider.fake.FakeProviderAdapter;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** Prompt detallado de punta a punta: 202, worker con el proveedor fake por el
 * AI Gateway, resultado consultable y entrada borrada al terminar. */
@TestPropertySource(properties = {
    "llm.evaluation.detailed-prompt.enabled=true",
    "llm.evaluation.detailed-prompt.poll-delay-ms=3600000"})
class EvaluationPromptDraftIT extends AbstractIntegrationIT {
  private static final String BODY = """
      {"teacher_prompt":"Evaluá si el alumno razona antes de pedir código.",
       "dimensions":[
        {"key":"autonomia","name":"Autonomía","weight":60,"description":"Intenta antes de pedir",
         "anchors":{"low":{"behavior":"Pide la solución","reference_score":20},
                    "medium":{"behavior":"Intenta poco","reference_score":55},
                    "high":{"behavior":"Prueba y explica","reference_score":90,"example":"Probé con un for"}}},
        {"key":"claridad","name":"Claridad","weight":40,"description":"Explica su duda",
         "anchors":{"low":{"behavior":"Confuso","reference_score":20},
                    "medium":{"behavior":"A medias","reference_score":55},
                    "high":{"behavior":"Claro","reference_score":90}}}]}""";

  @Autowired private AuthoringJobRunner runner;
  @MockitoBean CourseCalibrationPermissionPort calibrationPermissions;

  @BeforeEach
  void authoringModel() {
    seedFakeFunctionAssignment("generator", FakeProviderAdapter.EVALUATOR_AUTHORING_MODEL_ID);
    lenient().when(calibrationPermissions.permissionOf(any())).thenReturn(CalibrationPermission.ALLOWED);
  }

  private String base(UUID course) {
    return "/api/llm/courses/" + course + "/evaluation-prompt-drafts";
  }

  @Test
  void aTeacherGetsADetailedPromptOnceTheWorkerRuns() throws Exception {
    UUID course = UUID.randomUUID();
    var accepted = body(mvc.perform(asHumanTeacher(post(base(course)), course).content(BODY))
        .andExpect(status().isAccepted()));
    assertThat(accepted.path("state").asText()).isEqualTo("QUEUED");
    String id = accepted.path("id").asText();

    while (runner.runNext()) {
      // Corre lo encolado por este y otros tests del mismo contexto.
    }

    var done = body(mvc.perform(asHumanTeacher(get(base(course) + "/" + id), course)).andExpect(status().isOk()));
    assertThat(done.path("state").asText()).isEqualTo("COMPLETED");
    assertThat(done.path("result").path("detailed_prompt").asText()).isNotBlank();
    assertThat(done.path("result").path("warnings").get(0).path("type").asText()).isEqualTo("ASSUMPTION");
    assertThat(done.path("result").path("generator_version").asText()).isEqualTo("prompt-draft-v2");
    assertThat(jdbc.queryForObject("select input is null from llm.evaluator_authoring_jobs where id = ?::uuid",
        Boolean.class, id)).isTrue();
    UUID otherCourse = UUID.randomUUID();
    mvc.perform(asHumanTeacher(get(base(otherCourse) + "/" + id), otherCourse))
        .andExpect(status().isNotFound());
  }

  @Test
  void aCourseAwaitingAiCanAuthorADetailedPrompt() throws Exception {
    UUID course = UUID.randomUUID();
    when(modes.modeOf(course)).thenReturn(CourseAiMode.NO_AI);
    when(calibrationPermissions.permissionOf(course)).thenReturn(CalibrationPermission.ALLOWED);
    String id = body(mvc.perform(asHumanTeacher(post(base(course)), course).content(BODY))
        .andExpect(status().isAccepted())).path("id").asText();

    while (runner.runNext()) {
      // Corre lo encolado por este y otros tests del mismo contexto.
    }

    var done = body(mvc.perform(asHumanTeacher(get(base(course) + "/" + id), course)).andExpect(status().isOk()));
    assertThat(done.path("state").asText()).isEqualTo("COMPLETED");
    assertThat(done.path("result").path("detailed_prompt").asText()).isNotBlank();
  }

  @Test
  void aMissingCourseNeverReachesTheQueue() throws Exception {
    UUID course = UUID.randomUUID();
    when(calibrationPermissions.permissionOf(course)).thenReturn(CalibrationPermission.NOT_FOUND);
    mvc.perform(asHumanTeacher(post(base(course)), course).content(BODY)).andExpect(status().isNotFound());

    assertThat(jdbc.queryForObject("select count(*) from llm.evaluator_authoring_jobs where course_cohort_id = ?",
        Integer.class, course)).isZero();
  }

  @Test
  void anUnavailableCalibrationPermissionNeverReachesTheQueue() throws Exception {
    UUID course = UUID.randomUUID();
    when(calibrationPermissions.permissionOf(course)).thenReturn(CalibrationPermission.UNAVAILABLE);
    mvc.perform(asHumanTeacher(post(base(course)), course).content(BODY)).andExpect(status().isServiceUnavailable());

    assertThat(jdbc.queryForObject("select count(*) from llm.evaluator_authoring_jobs where course_cohort_id = ?",
        Integer.class, course)).isZero();
  }

  @Test
  void theSameKeyReturnsTheSameRequestAndAnotherBodyIsRejected() throws Exception {
    UUID course = UUID.randomUUID();
    String key = UUID.randomUUID().toString();
    String first = body(mvc.perform(asHumanTeacher(post(base(course)), course).header("Idempotency-Key", key)
        .content(BODY)).andExpect(status().isAccepted())).path("id").asText();
    String again = body(mvc.perform(asHumanTeacher(post(base(course)), course).header("Idempotency-Key", key)
        .content(BODY)).andExpect(status().isAccepted())).path("id").asText();

    assertThat(again).isEqualTo(first);
    mvc.perform(asHumanTeacher(post(base(course)), course).header("Idempotency-Key", key)
        .content(BODY.replace("razona", "piensa"))).andExpect(status().isUnprocessableEntity());
  }

  @Test
  void anInvalidRubricOrACourseWithoutAiNeverReachesTheQueue() throws Exception {
    UUID course = UUID.randomUUID();
    mvc.perform(asHumanTeacher(post(base(course)), course).content(BODY.replace("\"weight\":60", "\"weight\":0")))
        .andExpect(status().isUnprocessableEntity());

    UUID noAi = UUID.randomUUID();
    when(modes.modeOf(noAi)).thenReturn(CourseAiMode.NO_AI);
    when(calibrationPermissions.permissionOf(noAi)).thenReturn(CalibrationPermission.DENIED);
    mvc.perform(asHumanTeacher(post(base(noAi)), noAi).content(BODY)).andExpect(status().isConflict());

    assertThat(jdbc.queryForObject("select count(*) from llm.evaluator_authoring_jobs where course_cohort_id in (?, ?)",
        Integer.class, course, noAi)).isZero();
  }

  @Test
  void aJobWhoseLeaseExpiredAfterItsLastAttemptFailsInsteadOfRunningAgain() throws Exception {
    UUID course = UUID.randomUUID();
    String id = body(mvc.perform(asHumanTeacher(post(base(course)), course).content(BODY))
        .andExpect(status().isAccepted())).path("id").asText();
    jdbc.update("update llm.evaluator_authoring_jobs set status = 'RUNNING', attempts = 3,"
        + " lease_until = now() - interval '1 minute' where id = ?::uuid", id);

    while (runner.runNext()) {
      // Corre lo encolado por este y otros tests del mismo contexto.
    }

    var failed = body(mvc.perform(asHumanTeacher(get(base(course) + "/" + id), course)).andExpect(status().isOk()));
    assertThat(failed.path("state").asText()).isEqualTo("FAILED");
    assertThat(failed.path("error").asText()).isEqualTo(AuthoringJobRunner.AUTHORING_FAILED);
  }
}
