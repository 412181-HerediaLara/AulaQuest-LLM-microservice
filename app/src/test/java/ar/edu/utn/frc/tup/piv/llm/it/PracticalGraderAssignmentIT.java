package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

/** El evaluador de desafíos prácticos tiene modelo propio, global y por curso,
 * y asignarlo no toca al evaluador del tutor (V170). */
@Transactional
class PracticalGraderAssignmentIT extends AbstractIntegrationIT {
  private static final UUID ADMIN = UUID.randomUUID();

  @Autowired private FunctionModelConfigRepository configs;

  private static MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder request) {
    return request.header("X-Principal-Type", "user").header("X-User-Id", ADMIN.toString())
        .header("X-User-Roles", "ADMIN").contentType(MediaType.APPLICATION_JSON);
  }

  private JsonNode call(MockHttpServletRequestBuilder request, int status) throws Exception {
    var response = mvc.perform(admin(request)).andReturn().getResponse();
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
    return json.readTree(response.getContentAsString());
  }

  @Test
  void theAdminAssignsAGlobalModelToThePracticalGrader() throws Exception {
    String model = fakeDeployment("evaluator").toString();

    call(put("/api/llm/model-assignments/practical_grader")
        .header("Idempotency-Key", UUID.randomUUID().toString())
        .content("{\"model_deployment_id\":\"" + model + "\"}"), 200);

    assertThat(call(get("/api/llm/model-assignments/practical_grader"), 200)
        .get("model_deployment_id").asText()).isEqualTo(model);
    assertThat(configs.find(ModelFunction.PRACTICAL_GRADER).orElseThrow().modelDeploymentId())
        .isEqualTo(UUID.fromString(model));
  }

  @Test
  void aCourseChoosesItsPracticalGraderAndItRulesWithoutCalibration() throws Exception {
    UUID course = UUID.randomUUID();
    String base = "/api/llm/courses/" + course;
    String key = call(post(base + "/provider-credentials").content(
        "{\"provider_key\":\"fake\",\"display_name\":\"Fake del curso\",\"configuration\":{},\"secrets\":{}}"), 200)
        .get("id").asText();
    String own = call(post(base + "/provider-credentials/" + key + "/models")
        .content("{\"model_id\":\"fake-evaluator-v1\"}"), 200).get("id").asText();

    var grader = call(put(base + "/model-assignments/practical_grader")
        .content("{\"principal_model_deployment_id\":\"" + own + "\"}"), 200);

    assertThat(grader.get("source").asText()).isEqualTo("COURSE");
    assertThat(grader.get("activation_state").asText()).isEqualTo("ACTIVE");
    assertThat(configs.find(ModelFunction.PRACTICAL_GRADER, course).orElseThrow().modelDeploymentId())
        .isEqualTo(UUID.fromString(own));
    assertThat(configs.find(ModelFunction.EVALUATOR, course)).isEqualTo(configs.find(ModelFunction.EVALUATOR));
    assertThat(call(get(base + "/model-assignments"), 200).get("items").toString()).contains("PRACTICAL_GRADER");
  }
}
