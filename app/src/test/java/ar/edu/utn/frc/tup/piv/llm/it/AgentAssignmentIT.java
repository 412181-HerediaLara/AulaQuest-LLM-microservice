package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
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

/** El agente tiene función propia, global y por curso, y hereda del Tutor
 * mientras no tenga una fila propia (V182). */
@Transactional
class AgentAssignmentIT extends AbstractIntegrationIT {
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
  void withoutAnAgentRowTheAgentHasNoModelAndNeverShowsTheTutorOne() throws Exception {
    seedFakeFunctionAssignment("tutor", "fake-tutor-v1");
    configs.delete(ModelFunction.AGENT);

    var assignment = call(get("/api/llm/model-assignments/agent"), 200);

    assertThat(configs.find(ModelFunction.TUTOR)).as("el tutor sí tiene modelo").isPresent();
    assertThat(assignment.get("model_deployment_id").isNull()).as("sin modelo: el agente queda apagado").isTrue();
    assertThat(assignment.get("inherited_from").isNull()).isTrue();
    assertThat(configs.find(ModelFunction.AGENT)).isEmpty();
  }

  @Test
  void theAdminAssignsAndRemovesAGlobalAgentModel() throws Exception {
    String model = fakeDeployment("evaluator").toString();

    call(put("/api/llm/model-assignments/agent")
        .header("Idempotency-Key", UUID.randomUUID().toString())
        .content("{\"model_deployment_id\":\"" + model + "\"}"), 200);

    var assigned = call(get("/api/llm/model-assignments/agent"), 200);
    assertThat(assigned.get("model_deployment_id").asText()).isEqualTo(model);
    assertThat(assigned.get("inherited_from").isNull()).isTrue();
    assertThat(configs.find(ModelFunction.AGENT).orElseThrow().modelDeploymentId())
        .isEqualTo(UUID.fromString(model));

    seedFakeFunctionAssignment("tutor", "fake-tutor-v1");
    var back = call(delete("/api/llm/model-assignments/agent"), 200);

    assertThat(back.get("model_deployment_id").isNull()).as("borrar no vuelve al modelo del tutor").isTrue();
    assertThat(back.get("inherited_from").isNull()).isTrue();
    assertThat(configs.find(ModelFunction.AGENT)).isEmpty();
    assertThat(configs.find(ModelFunction.TUTOR)).as("el tutor no se toca").isPresent();
  }

  @Test
  void aCourseChoosesItsAgentModelAndCanReturnToTheGlobalOne() throws Exception {
    UUID course = UUID.randomUUID();
    String base = "/api/llm/courses/" + course;
    String key = call(post(base + "/provider-credentials").content(
        "{\"provider_key\":\"fake\",\"display_name\":\"Fake del curso\",\"configuration\":{},\"secrets\":{}}"), 200)
        .get("id").asText();
    String own = call(post(base + "/provider-credentials/" + key + "/models")
        .content("{\"model_id\":\"fake-evaluator-v1\"}"), 200).get("id").asText();

    var grader = call(put(base + "/model-assignments/agent")
        .content("{\"principal_model_deployment_id\":\"" + own + "\"}"), 200);

    assertThat(grader.get("source").asText()).isEqualTo("COURSE");
    // inherited_from es nullable y opcional: sin herencia no viaja.
    assertThat(grader.hasNonNull("inherited_from")).isFalse();
    assertThat(configs.find(ModelFunction.AGENT, course).orElseThrow().modelDeploymentId())
        .isEqualTo(UUID.fromString(own));
    assertThat(call(get(base + "/model-assignments"), 200).get("items").toString())
        .contains("AGENT");

    var back = call(delete(base + "/model-assignments/agent"), 200);

    assertThat(back.get("source").asText()).isEqualTo("GLOBAL");
    assertThat(configs.find(ModelFunction.AGENT, course)).isEqualTo(configs.find(ModelFunction.AGENT));
  }

  @Test
  void aCourseWithItsOwnTutorAndNoAgentConfigurationShowsTheAgentWithoutModel() throws Exception {
    UUID course = UUID.randomUUID();
    String base = "/api/llm/courses/" + course;
    String key = call(post(base + "/provider-credentials").content(
        "{\"provider_key\":\"fake\",\"display_name\":\"Fake del curso\",\"configuration\":{},\"secrets\":{}}"), 200)
        .get("id").asText();
    String tutorModel = call(post(base + "/provider-credentials/" + key + "/models")
        .content("{\"model_id\":\"fake-evaluator-v1\"}"), 200).get("id").asText();
    configs.delete(ModelFunction.AGENT);
    configs.delete(ModelFunction.TUTOR);
    call(put(base + "/model-assignments/tutor")
        .content("{\"principal_model_deployment_id\":\"" + tutorModel + "\"}"), 200);

    var items = call(get(base + "/model-assignments"), 200).get("items");
    JsonNode agent = null;
    for (JsonNode item : items) {
      if ("AGENT".equals(item.get("function").asText())) {
        agent = item;
      }
    }

    assertThat(agent).isNotNull();
    assertThat(agent.get("source").asText()).isEqualTo("GLOBAL");
    assertThat(agent.hasNonNull("principal_model_deployment_id"))
        .as("el modelo del tutor del curso (" + tutorModel + ") ya no es el del agente").isFalse();
    assertThat(agent.hasNonNull("inherited_from")).isFalse();
  }
}
