package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialAdminRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialAdminPort.PreviousRequestLimit;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

/** Per-deployment request size limit against a real database: the first limit
 * of a deployment (previous value NULL), a replacement, clearing it, and a
 * deployment that does not exist. */
@Transactional
class ProviderRequestLimitIT extends AbstractIntegrationIT {
  private static final String BASE = "/api/llm/admin";

  private static final UUID ADMIN = UUID.randomUUID();

  @Autowired
  private ProviderCredentialAdminRepository repository;

  private static MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder request) {
    return request.header("X-Principal-Type", "user").header("X-User-Id", ADMIN.toString())
        .header("X-User-Roles", "ADMIN").contentType(MediaType.APPLICATION_JSON);
  }

  private JsonNode ok(MockHttpServletRequestBuilder request) throws Exception {
    String content = mvc.perform(admin(request)).andExpect(status().isOk()).andReturn().getResponse()
        .getContentAsString();
    return json.readTree(content);
  }

  private UUID newDeployment() throws Exception {
    String credential = ok(post(BASE + "/provider-credentials").content(
        "{\"provider_key\":\"fake\",\"display_name\":\"Limit " + UUID.randomUUID()
            + "\",\"configuration\":{},\"secrets\":{\"apiKey\":\"gsk_abcdefghij1234a91F\"}}")).get("id").asText();
    return UUID.fromString(ok(post(BASE + "/provider-credentials/" + credential + "/models")
        .content("{\"model_id\":\"fake-tutor-valid\"}")).get("id").asText());
  }

  private Integer storedLimit(UUID deployment) {
    return jdbc.queryForObject("select max_request_tokens from llm.model_deployments where id=?", Integer.class,
        deployment);
  }

  @Test
  void theFirstLimitOfADeploymentIsStoredEvenThoughItsPreviousValueIsNull() throws Exception {
    UUID deployment = newDeployment();
    assertThat(storedLimit(deployment)).isNull();

    JsonNode first = ok(put(BASE + "/model-deployments/" + deployment + "/request-limit")
        .content("{\"max_request_tokens\":6500}"));

    assertThat(first.get("max_request_tokens").asInt()).isEqualTo(6500);
    assertThat(storedLimit(deployment)).isEqualTo(6500);
  }

  @Test
  void aLimitCanBeReplacedAndThenCleared() throws Exception {
    UUID deployment = newDeployment();
    String path = BASE + "/model-deployments/" + deployment + "/request-limit";

    ok(put(path).content("{\"max_request_tokens\":6500}"));
    JsonNode replaced = ok(put(path).content("{\"max_request_tokens\":7000}"));
    JsonNode cleared = ok(put(path).content("{\"max_request_tokens\":null}"));

    assertThat(replaced.get("max_request_tokens").asInt()).isEqualTo(7000);
    assertThat(cleared.get("max_request_tokens").isNull()).isTrue();
    assertThat(storedLimit(deployment)).isNull();
  }

  @Test
  void theRepositoryTellsAMissingLimitFromAMissingDeployment() throws Exception {
    UUID deployment = newDeployment();

    var withoutLimit = repository.replaceMaxRequestTokens(deployment, 6500);
    var withLimit = repository.replaceMaxRequestTokens(deployment, 7000);
    var missing = repository.replaceMaxRequestTokens(UUID.randomUUID(), 7000);

    assertThat(withoutLimit).contains(new PreviousRequestLimit(null));
    assertThat(withLimit).contains(new PreviousRequestLimit(6500));
    assertThat(missing).isEmpty();
  }

  @Test
  void aDeploymentThatDoesNotExistAnswersNotFound() throws Exception {
    mvc.perform(admin(put(BASE + "/model-deployments/" + UUID.randomUUID() + "/request-limit")
        .content("{\"max_request_tokens\":6500}"))).andExpect(status().isNotFound());
  }
}
