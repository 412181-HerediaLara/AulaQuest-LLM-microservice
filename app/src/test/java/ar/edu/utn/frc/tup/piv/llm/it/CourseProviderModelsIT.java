package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelCandidateRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationWorkflowService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseEvaluatorCalibrationService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

/** ADR-027 F5/F6 de punta a punta contra Postgres real: keys del curso, modelos
 * por función por curso, que al invocar rija lo del curso o lo global y que el
 * evaluador del curso se active con su calibración base y la del curso (ADR-027,
 * diseño §9.3; ADR-018, D-4). */
@Transactional
class CourseProviderModelsIT extends AbstractIntegrationIT {
  private static final UUID ADMIN = UUID.randomUUID();

  private static final CallerIdentity TEACHER_CALLER =
      new CallerIdentity("admin-service", ADMIN, "request", "trace");

  @Autowired private FunctionModelConfigRepository configs;
  @Autowired private FunctionModelCandidateRepository chains;
  @Autowired private CourseEvaluatorCalibrationService courseEvaluators;
  @Autowired private CalibrationWorkflowService workflow;

  private static MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder request) {
    return request.header("X-Principal-Type", "user").header("X-User-Id", ADMIN.toString())
        .header("X-User-Roles", "ADMIN").contentType(MediaType.APPLICATION_JSON);
  }

  private JsonNode call(MockHttpServletRequestBuilder request, int status) throws Exception {
    var response = mvc.perform(admin(request)).andReturn().getResponse();
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
    String body = response.getContentAsString();
    return body.isEmpty() ? json.nullNode() : json.readTree(body);
  }

  private static List<String> ids(JsonNode items, String field) {
    List<String> ids = new ArrayList<>();
    items.forEach(item -> ids.add(item.get(field).asText()));
    return ids;
  }

  @Test
  void aCourseUsesItsOwnKeyAndModelsWithoutTouchingTheRest() throws Exception {
    UUID course = UUID.randomUUID();
    UUID other = UUID.randomUUID();
    String base = "/api/llm/courses/" + course;
    assertThat(call(get(base + "/providers"), 200).get("items").toString()).contains("\"fake\"");
    assertThat(call(get(base + "/secret-store/status"), 200).has("reachable")).isTrue();

    String key = call(post(base + "/provider-credentials").content(
        "{\"provider_key\":\"fake\",\"display_name\":\"Fake del curso\",\"configuration\":{},\"secrets\":{}}"), 200)
        .get("id").asText();
    assertThat(ids(call(get(base + "/provider-credentials"), 200).get("items"), "id")).containsExactly(key);
    assertThat(ids(call(get("/api/llm/admin/provider-credentials"), 200).get("items"), "id")).doesNotContain(key);
    call(post("/api/llm/courses/" + other + "/provider-credentials/" + key + "/connection-test"), 404);

    String own = call(post(base + "/provider-credentials/" + key + "/models")
        .content("{\"model_id\":\"fake-tutor-valid\"}"), 200).get("id").asText();
    assertThat(ids(call(get(base + "/model-deployments"), 200).get("items"), "id")).contains(own);
    assertThat(ids(call(get("/api/llm/courses/" + other + "/model-deployments"), 200).get("items"), "id"))
        .doesNotContain(own);

    var global = mvc.perform(admin(put("/api/llm/model-assignments/moderator"))
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .content("{\"model_deployment_id\":\"" + own + "\"}"))
        .andReturn().getResponse();
    assertThat(global.getStatus()).isBetween(400, 499);

    var moderator = call(put(base + "/model-assignments/moderator")
        .content("{\"principal_model_deployment_id\":\"" + own + "\"}"), 200);
    assertThat(moderator.get("source").asText()).isEqualTo("COURSE");
    assertThat(configs.find(ModelFunction.MODERATOR, course).orElseThrow().modelDeploymentId())
        .isEqualTo(UUID.fromString(own));
    assertThat(configs.find(ModelFunction.MODERATOR, other)).isEqualTo(configs.find(ModelFunction.MODERATOR));
    // HU 10113: el Gateway sabe que rige la elección del curso y no cae a los respaldos globales.
    assertThat(configs.courseOverrides(ModelFunction.MODERATOR, course)).isTrue();
    assertThat(configs.courseOverrides(ModelFunction.MODERATOR, other)).isFalse();
    assertThat(configs.courseOverrides(ModelFunction.MODERATOR, null)).isFalse();

    String globalTutor = call(get("/api/llm/model-assignments/tutor"), 200).get("model_deployment_id").asText();
    call(put(base + "/model-assignments/tutor").content(
        "{\"principal_model_deployment_id\":\"" + own + "\",\"backups\":[{\"model_deployment_id\":\""
            + globalTutor + "\",\"priority\":1}]}"), 200);
    var chain = chains.loadRuntime(ModelFunction.TUTOR, course);
    assertThat(chain.candidates()).extracting(c -> c.deployment().id().toString()).containsExactly(own, globalTutor);
    assertThat(chains.loadRuntime(ModelFunction.TUTOR, other).candidates().getFirst().deployment().id().toString())
        .isEqualTo(globalTutor);

    var evaluator = call(put(base + "/model-assignments/evaluator")
        .content("{\"principal_model_deployment_id\":\"" + own + "\"}"), 200);
    assertThat(evaluator.get("activation_state").asText()).isEqualTo("PENDING_CALIBRATION");
    assertThat(configs.find(ModelFunction.EVALUATOR, course)).isEqualTo(configs.find(ModelFunction.EVALUATOR));
    assertThat(configs.courseOverrides(ModelFunction.EVALUATOR, course)).isFalse();

    var inUse = call(delete(base + "/provider-credentials/" + key), 409);
    assertThat(inUse.get("usages").toString()).contains("curso " + course);
    assertThat(call(get("/api/llm/admin/course-model-overrides"), 200).get("items").toString())
        .contains(course.toString());

    var listed = call(get(base + "/model-assignments"), 200).get("items");
    assertThat(listed.get(1).get("source").asText()).isEqualTo("COURSE");
    assertThat(call(delete(base + "/model-assignments/moderator"), 200).get("source").asText()).isEqualTo("GLOBAL");
    assertThat(configs.find(ModelFunction.MODERATOR, course)).isEqualTo(configs.find(ModelFunction.MODERATOR));
    assertThat(configs.courseOverrides(ModelFunction.MODERATOR, course)).isFalse();
  }

  @Test
  void activatingTheCourseCalibrationOfItsOwnEvaluatorMakesTheCourseUseIt() throws Exception {
    UUID course = UUID.randomUUID();
    UUID own = pendingCourseEvaluator(course);
    assertThat(courseEvaluators.courseEvaluator(course)).contains(own);
    assertThat(configs.find(ModelFunction.EVALUATOR, course)).isEqualTo(configs.find(ModelFunction.EVALUATOR));

    passedBaseRun(own);
    workflow.activate(course, passedRun(course, own), TEACHER_CALLER);

    assertThat(configs.find(ModelFunction.EVALUATOR, course).orElseThrow().modelDeploymentId()).isEqualTo(own);
    assertThat(evaluatorState(course)).isEqualTo("ACTIVE");
  }

  @Test
  void withoutTheBaseCalibrationTheCourseEvaluatorStaysPending() throws Exception {
    UUID course = UUID.randomUUID();
    UUID own = pendingCourseEvaluator(course);

    workflow.activate(course, passedRun(course, own), TEACHER_CALLER);

    assertThat(configs.find(ModelFunction.EVALUATOR, course)).isEqualTo(configs.find(ModelFunction.EVALUATOR));
    assertThat(evaluatorState(course)).isEqualTo("PENDING_CALIBRATION");
  }

  @Test
  void activatingACalibrationOfAnotherModelLeavesTheCourseEvaluatorPending() throws Exception {
    UUID course = UUID.randomUUID();
    pendingCourseEvaluator(course);
    UUID globalEvaluator = UUID.fromString(
        call(get("/api/llm/model-assignments/evaluator"), 200).get("model_deployment_id").asText());

    workflow.activate(course, passedRun(course, globalEvaluator), TEACHER_CALLER);

    assertThat(configs.find(ModelFunction.EVALUATOR, course)).isEqualTo(configs.find(ModelFunction.EVALUATOR));
    assertThat(evaluatorState(course)).isEqualTo("PENDING_CALIBRATION");
  }

  /** @return el estado de activación del evaluador del curso, como lo lista la API */
  private String evaluatorState(UUID course) throws Exception {
    for (JsonNode item : call(get("/api/llm/courses/" + course + "/model-assignments"), 200).get("items")) {
      if ("EVALUATOR".equals(item.get("function").asText())) {
        return item.get("activation_state").asText();
      }
    }
    throw new AssertionError("el curso no lista el evaluador");
  }

  /** Key y modelo propios del curso, elegidos como su evaluador (queda pendiente de calibración). */
  private UUID pendingCourseEvaluator(UUID course) throws Exception {
    String base = "/api/llm/courses/" + course;
    String key = call(post(base + "/provider-credentials").content(
        "{\"provider_key\":\"fake\",\"display_name\":\"Fake evaluador\",\"configuration\":{},\"secrets\":{}}"), 200)
        .get("id").asText();
    UUID own = UUID.fromString(call(post(base + "/provider-credentials/" + key + "/models")
        .content("{\"model_id\":\"fake-evaluator-valid\"}"), 200).get("id").asText());
    call(put(base + "/model-assignments/evaluator")
        .content("{\"principal_model_deployment_id\":\"" + own + "\"}"), 200);
    return own;
  }

  /** Calibración base (de la plataforma) aprobada para {@code deployment}. */
  private void passedBaseRun(UUID deployment) {
    UUID rubricFamily = UUID.randomUUID();
    UUID rubric = UUID.randomUUID();
    UUID goldenFamily = UUID.randomUUID();
    UUID golden = UUID.randomUUID();
    jdbc.update("insert into llm.rubric_families(id,scope,course_id,name,next_version,created_by_user_id, organization_id)"
        + " values (?,'PLATFORM',null,?,2,?, 'a0000000-0000-4000-8000-000000000001')", rubricFamily, "base-rubric-" + rubricFamily, ADMIN);
    jdbc.update("insert into llm.rubric_version_v2(id,family_id,version_no,state,created_by_user_id,"
        + "published_at,name) values (?, ?, 1, 'DRAFT', ?, null, 'Base')", rubric, rubricFamily, ADMIN);
    jdbc.update("insert into llm.golden_set_families(id,scope,course_id,name,next_version,created_by_user_id, organization_id)"
        + " values (?,'PLATFORM',null,?,2,?, 'a0000000-0000-4000-8000-000000000001')", goldenFamily, "base-golden-" + goldenFamily, ADMIN);
    jdbc.update("insert into llm.golden_set_versions(id,family_id,version_no,state,created_by_user_id,"
        + "published_at) values (?, ?, 1, 'DRAFT', ?, null)", golden, goldenFamily, ADMIN);
    jdbc.update("insert into llm.calibration_runs(id,course_id,rubric_version_id,golden_set_version_id,"
        + "model_deployment_id,reason,created_by_user_id,state,stage,finished_at) values (?, null, ?, ?, ?,"
        + " 'MANUAL', ?, 'PASSED', 'PLATFORM', now())", UUID.randomUUID(), rubric, golden, deployment, ADMIN);
  }

  /** Corrida PASSED del curso, con rúbrica y golden set propios, que calibró {@code deployment}. */
  private UUID passedRun(UUID course, UUID deployment) {
    UUID rubricFamily = UUID.randomUUID();
    UUID rubric = UUID.randomUUID();
    UUID goldenFamily = UUID.randomUUID();
    UUID golden = UUID.randomUUID();
    UUID run = UUID.randomUUID();
    jdbc.update("insert into llm.rubric_families(id,scope,course_id,name,next_version,created_by_user_id, organization_id)"
        + " values (?,'COURSE',?,?,2,?, 'a0000000-0000-4000-8000-000000000001')", rubricFamily, course, "rubric-" + rubricFamily, ADMIN);
    jdbc.update("insert into llm.rubric_version_v2(id,family_id,version_no,state,created_by_user_id,"
        + "published_at,name) values (?, ?, 1, 'DRAFT', ?, null, 'Rubrica')", rubric, rubricFamily, ADMIN);
    jdbc.update("insert into llm.golden_set_families(id,scope,course_id,name,next_version,created_by_user_id, organization_id)"
        + " values (?,'COURSE',?,?,2,?, 'a0000000-0000-4000-8000-000000000001')", goldenFamily, course, "golden-" + goldenFamily, ADMIN);
    jdbc.update("insert into llm.golden_set_versions(id,family_id,version_no,state,created_by_user_id,"
        + "published_at) values (?, ?, 1, 'DRAFT', ?, null)", golden, goldenFamily, ADMIN);
    jdbc.update("insert into llm.calibration_runs(id,course_id,rubric_version_id,golden_set_version_id,"
        + "model_deployment_id,reason,created_by_user_id,state,finished_at) values (?, ?, ?, ?, ?,"
        + " 'MANUAL', ?, 'PASSED', now())", run, course, rubric, golden, deployment, ADMIN);
    return run;
  }
}
