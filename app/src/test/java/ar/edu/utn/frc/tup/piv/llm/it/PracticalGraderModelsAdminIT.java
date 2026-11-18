package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.PracticalGraderAllowedModels;
import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

/** The models an organization admits for practical grading, against Postgres. */
@Transactional
class PracticalGraderModelsAdminIT extends AbstractIntegrationIT {
  private static final String ROUTE = "/api/llm/admin/practical-grader-models";
  private static final String BODY = "{\"models\":[{\"provider_key\":\"openai-compatible\","
      + "\"model_id\":\"deepseek-v4.1-flash\"}]}";

  @Autowired
  private PracticalGraderAllowedModels allowed;

  private MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder request) {
    return GatewayHeaders.humanAs(GatewayHeaders.ADMIN, "ADMIN").apply(request)
        .header("X-Organization-Id", TestOrganization.ID.toString()).contentType(MediaType.APPLICATION_JSON);
  }

  private JsonNode call(MockHttpServletRequestBuilder request, int status) throws Exception {
    var response = mvc.perform(request).andReturn().getResponse();
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
    return json.readTree(response.getContentAsString());
  }

  @Test
  void anEmptyListAdmitsAnyChatModel() throws Exception {
    assertThat(call(admin(get(ROUTE)), 200).get("models")).isEmpty();
    assertThat(allowed.admits(TestOrganization.ID, "openai-compatible", "any-model")).isTrue();
  }

  @Test
  void theAdminReplacesTheWholeList() throws Exception {
    JsonNode saved = call(admin(put(ROUTE).content(BODY)), 200);

    assertThat(saved.get("models")).hasSize(1);
    assertThat(saved.get("models").get(0).get("model_id").asText()).isEqualTo("deepseek-v4.1-flash");
    assertThat(allowed.admits(TestOrganization.ID, "OpenAI-Compatible", "DeepSeek-V4.1-Flash")).isTrue();
    assertThat(allowed.admits(TestOrganization.ID, "openai-compatible", "other")).isFalse();

    JsonNode cleared = call(admin(put(ROUTE).content("{\"models\":[]}")), 200);

    assertThat(cleared.get("models")).isEmpty();
    assertThat(allowed.admits(TestOrganization.ID, "openai-compatible", "other")).isTrue();
  }

  @Test
  void aDuplicatedOrIncompleteEntryIsRejectedWithoutStoringAnything() throws Exception {
    for (String attempt : new String[] {
        "{\"models\":[{\"provider_key\":\"p\",\"model_id\":\"m\"},{\"provider_key\":\"P\",\"model_id\":\"M\"}]}",
        "{\"models\":[{\"provider_key\":\"p\"}]}", "{}"}) {
      assertThat(call(admin(put(ROUTE).content(attempt)), 422).get("code").asText()).isEqualTo("VALIDATION_ERROR");
    }
    assertThat(allowed.list(TestOrganization.ID)).isEmpty();
  }

  @Test
  void theListIsPerOrganization() {
    UUID other = UUID.randomUUID();
    allowed.replace(other, List.of(new PracticalGraderAllowedModels.Model("openai-compatible", "only-there")),
        GatewayHeaders.ADMIN, Instant.now());

    assertThat(allowed.admits(TestOrganization.ID, "openai-compatible", "something")).isTrue();
    assertThat(allowed.admits(other, "openai-compatible", "something")).isFalse();
    assertThat(allowed.list(TestOrganization.ID)).isEmpty();
  }

  @Test
  void onlyAnAdminCanReplaceTheList() throws Exception {
    var teacher = GatewayHeaders.humanAs(GatewayHeaders.PROFESSOR, "PROFESSOR");
    for (MockHttpServletRequestBuilder request : new MockHttpServletRequestBuilder[] {get(ROUTE),
        put(ROUTE).content(BODY)}) {
      var response = mvc.perform(teacher.apply(request).header("X-Organization-Id", TestOrganization.ID.toString())
          .contentType(MediaType.APPLICATION_JSON)).andReturn().getResponse();
      assertThat(response.getStatus()).isEqualTo(403);
    }
    assertThat(allowed.list(TestOrganization.ID)).isEmpty();
  }
}
