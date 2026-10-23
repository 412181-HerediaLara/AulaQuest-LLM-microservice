package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.UUID;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

/**
 * A course assigns the authoring copilot like any other course function: the response and the
 * listing expose it as {@code AUTHORING}.
 */
@Transactional
class AuthoringCourseAssignmentIT extends AbstractIntegrationIT {
  private static final UUID ADMIN = UUID.randomUUID();

  @Autowired private FunctionModelConfigRepository configs;

  private static MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder request) {
    return request
        .header("X-Principal-Type", "user")
        .header("X-User-Id", ADMIN.toString())
        .header("X-User-Roles", "ADMIN")
        .contentType(MediaType.APPLICATION_JSON);
  }

  private JsonNode call(MockHttpServletRequestBuilder request, int status) throws Exception {
    var response = mvc.perform(admin(request)).andReturn().getResponse();
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
    return json.readTree(response.getContentAsString());
  }

  @Test
  void aCourseAssignsTheAuthoringCopilotAndListsIt() throws Exception {
    UUID course = UUID.randomUUID();
    String base = "/api/llm/courses/" + course;
    String key =
        call(
                post(base + "/provider-credentials")
                    .content(
                        "{\"provider_key\":\"fake\",\"display_name\":\"Course fake\","
                            + "\"configuration\":{},\"secrets\":{}}"),
                200)
            .get("id")
            .asText();
    String own =
        call(
                post(base + "/provider-credentials/" + key + "/models")
                    .content("{\"model_id\":\"fake-tutor-valid\"}"),
                200)
            .get("id")
            .asText();

    var authoring =
        call(
            put(base + "/model-assignments/authoring")
                .content("{\"principal_model_deployment_id\":\"" + own + "\"}"),
            200);

    assertThat(authoring.get("function").asText()).isEqualTo("AUTHORING");
    assertThat(authoring.get("source").asText()).isEqualTo("COURSE");
    assertThat(authoring.get("activation_state").asText()).isEqualTo("ACTIVE");
    assertThat(authoring.get("principal_model_deployment_id").asText()).isEqualTo(own);
    assertThat(configs.find(ModelFunction.AUTHORING, course).orElseThrow().modelDeploymentId())
        .isEqualTo(UUID.fromString(own));

    JsonNode listed = call(get(base + "/model-assignments"), 200).get("items");
    JsonNode item =
        StreamSupport.stream(listed.spliterator(), false)
            .filter(candidate -> "AUTHORING".equals(candidate.get("function").asText()))
            .findFirst()
            .orElseThrow();
    assertThat(item.get("source").asText()).isEqualTo("COURSE");
    assertThat(item.get("principal_model_deployment_id").asText()).isEqualTo(own);
  }
}
