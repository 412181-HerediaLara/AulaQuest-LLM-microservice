package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelCandidateRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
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
 * por función por curso y que al invocar rija lo del curso o lo global. */
@Transactional
class CourseProviderModelsIT extends AbstractIntegrationIT {
  private static final UUID ADMIN = UUID.randomUUID();

  @Autowired private FunctionModelConfigRepository configs;
  @Autowired private FunctionModelCandidateRepository chains;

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

    var inUse = call(delete(base + "/provider-credentials/" + key), 409);
    assertThat(inUse.get("usages").toString()).contains("curso " + course);
    assertThat(call(get("/api/llm/admin/course-model-overrides"), 200).get("items").toString())
        .contains(course.toString());

    var listed = call(get(base + "/model-assignments"), 200).get("items");
    assertThat(listed.get(1).get("source").asText()).isEqualTo("COURSE");
    assertThat(call(delete(base + "/model-assignments/moderator"), 200).get("source").asText()).isEqualTo("GLOBAL");
    assertThat(configs.find(ModelFunction.MODERATOR, course)).isEqualTo(configs.find(ModelFunction.MODERATOR));
  }
}
