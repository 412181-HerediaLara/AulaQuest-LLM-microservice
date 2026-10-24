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

/** El generador de teóricos se puede asignar por curso (V182) sin tocar el
 * modelo global ni otras funciones. */
@Transactional
class GeneratorCourseAssignmentIT extends AbstractIntegrationIT {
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
  void aCourseChoosesItsGeneratorAndCanReturnToTheGlobalOne() throws Exception {
    UUID course = UUID.randomUUID();
    String base = "/api/llm/courses/" + course;
    String key = call(post(base + "/provider-credentials").content(
        "{\"provider_key\":\"fake\",\"display_name\":\"Fake del curso\",\"configuration\":{},\"secrets\":{}}"), 200)
        .get("id").asText();
    String own = call(post(base + "/provider-credentials/" + key + "/models")
        .content("{\"model_id\":\"fake-evaluator-v1\"}"), 200).get("id").asText();

    var assigned = call(put(base + "/model-assignments/generator")
        .content("{\"principal_model_deployment_id\":\"" + own + "\"}"), 200);

    assertThat(assigned.get("source").asText()).isEqualTo("COURSE");
    // inherited_from es nullable y opcional: sin herencia no viaja.
    assertThat(assigned.hasNonNull("inherited_from")).isFalse();
    assertThat(configs.find(ModelFunction.GENERATOR, course).orElseThrow().modelDeploymentId())
        .isEqualTo(UUID.fromString(own));
    assertThat(call(get(base + "/model-assignments"), 200).get("items").toString())
        .contains("GENERATOR");

    var back = call(delete(base + "/model-assignments/generator"), 200);

    assertThat(back.get("source").asText()).isEqualTo("GLOBAL");
    assertThat(configs.find(ModelFunction.GENERATOR, course))
        .isEqualTo(configs.find(ModelFunction.GENERATOR));
  }
}
