package ar.edu.utn.frc.tup.piv.llm.it;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.AssignedModerationClassifiers;
import com.fasterxml.jackson.databind.JsonNode;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Integración de moderación social del chat con Jev,
 * Safeguard y Omni Moderation (AC-10, AC-11).
 */
class JevSocialModerationIT extends AbstractIntegrationIT {

  private static final String CANDIDATES = "/api/llm/model-assignments/social_moderation/candidates";
  private static final String DECISIONS = "/api/llm/moderation/v1/decisions";
  private static final String JEV_MODEL = "typesafe/jev-1.13";
  private static final String SAFEGUARD_MODEL = "openai/gpt-oss-safeguard-20b";
  private static final String OMNI_MODEL = "omni-moderation-latest";

  @Autowired
  private AssignedModerationClassifiers assigned;

  private WireMockServer wireMock;
  private String baseUrl;
  private UUID previousGlobalSocialDeployment;
  private boolean hadPreviousGlobalSocial;
  private List<BackupRecord> previousBackups;

  @BeforeEach
  void setUpWireMock() {
    wireMock = new WireMockServer(wireMockConfig().bindAddress("127.0.0.1").dynamicPort());
    wireMock.start();
    baseUrl = "http://127.0.0.1:" + wireMock.port() + "/api/v1";

    var existingPrincipal = jdbc.query(
        "select model_deployment_id from llm.function_model_config where function = 'social_moderation'",
        rs -> rs.next() ? rs.getObject(1, UUID.class) : null);
    if (existingPrincipal != null) {
      hadPreviousGlobalSocial = true;
      previousGlobalSocialDeployment = existingPrincipal;
    } else {
      hadPreviousGlobalSocial = false;
      previousGlobalSocialDeployment = null;
    }
    previousBackups = jdbc.query(
        "select priority, model_deployment_id from llm.function_model_backups where function = 'social_moderation'",
        (rs, rowNum) -> new BackupRecord(rs.getInt(1), rs.getObject(2, UUID.class)));
  }

  @AfterEach
  void tearDownWireMock() {
    if (wireMock != null) {
      wireMock.stop();
    }
    if (hadPreviousGlobalSocial && previousGlobalSocialDeployment != null) {
      jdbc.update(
          "insert into llm.function_model_config (organization_id, function, model_deployment_id, enabled, updated_at) "
              + "values ('a0000000-0000-4000-8000-000000000001'::uuid, 'social_moderation', ?, true, now()) on conflict (organization_id, function) do update set "
              + "model_deployment_id = excluded.model_deployment_id, enabled = true, updated_at = now()",
          previousGlobalSocialDeployment);
    } else {
      jdbc.update("delete from llm.function_model_config where function = 'social_moderation'");
    }
    jdbc.update("delete from llm.function_model_backups where function = 'social_moderation'");
    if (previousBackups != null) {
      for (BackupRecord backup : previousBackups) {
        jdbc.update(
            "insert into llm.function_model_backups (organization_id, function, priority, model_deployment_id) values ('a0000000-0000-4000-8000-000000000001'::uuid, 'social_moderation', ?, ?)",
            backup.priority(), backup.deploymentId());
      }
    }
    assigned.refresh();
  }

  // AC-10: moderación del chat sin Jev asignado (Safeguard y Omni respaldo).
  // Mismos resultados que hoy, sin llamadas a /alpha/decisions de Jev.
  @Test
  void ac10_moderationWithoutJevUsesSafeguardAndOmniAsConfigured() throws Exception {
    UUID safeguardId = registerCredentialAndModel(SAFEGUARD_MODEL);
    UUID omniId = registerCredentialAndModel(OMNI_MODEL);
    assignCandidates(safeguardId, omniId);

    wireMock.stubFor(WireMock.post(urlEqualTo("/api/v1/chat/completions"))
        .willReturn(aResponse()
            .withHeader("Content-Type", "application/json")
            .withBody("{\"choices\":[{\"message\":{\"content\":\"{\\\"violation\\\":1,\\\"category\\\":\\\"INSULT\\\"}\"}}],"
                + "\"usage\":{\"prompt_tokens\":50,\"completion_tokens\":5}}")));

    String key = newKey("ac10");
    JsonNode verdict = decide(key, "mensaje sin jev " + UUID.randomUUID());

    assertThat(verdict.get("decision").asText()).isEqualTo("BLOCK");
    assertThat(verdict.get("severity").asText()).isEqualTo("MEDIUM");
    assertThat(verdict.get("category").asText()).isEqualTo("OFFENSIVE");

    wireMock.verify(postRequestedFor(urlEqualTo("/api/v1/chat/completions")));
    wireMock.verify(0, postRequestedFor(urlEqualTo("/api/alpha/decisions")));
  }

  // AC-11: con Safeguard principal y Jev respaldo, Safeguard exitoso no
  // invoca a Jev.
  @Test
  void ac11_safeguardPrincipalWithJevBackup_safeguardSuccessDoesNotCallJev() throws Exception {
    UUID safeguardId = registerCredentialAndModel(SAFEGUARD_MODEL);
    UUID jevId = registerCredentialAndModel(JEV_MODEL);
    assignCandidates(safeguardId, jevId);

    wireMock.stubFor(WireMock.post(urlEqualTo("/api/v1/chat/completions"))
        .willReturn(aResponse()
            .withHeader("Content-Type", "application/json")
            .withBody("{\"choices\":[{\"message\":{\"content\":\"{\\\"violation\\\":1,\\\"category\\\":\\\"INSULT\\\"}\"}}],"
                + "\"usage\":{\"prompt_tokens\":40,\"completion_tokens\":4}}")));

    String key = newKey("sg-ok");
    JsonNode verdict = decide(key, "insulto " + UUID.randomUUID());

    assertThat(verdict.get("decision").asText()).isEqualTo("BLOCK");
    assertThat(verdict.get("severity").asText()).isEqualTo("MEDIUM");
    assertThat(verdict.get("category").asText()).isEqualTo("OFFENSIVE");

    wireMock.verify(postRequestedFor(urlEqualTo("/api/v1/chat/completions")));
    wireMock.verify(0, postRequestedFor(urlEqualTo("/api/alpha/decisions")));
  }

  // AC-11: con Safeguard principal y Jev respaldo, fallo 500 de Safeguard
  // deriva a Jev.
  @Test
  void ac11_safeguardPrincipalWithJevBackup_safeguardFailureFallsBackToJev() throws Exception {
    UUID safeguardId = registerCredentialAndModel(SAFEGUARD_MODEL);
    UUID jevId = registerCredentialAndModel(JEV_MODEL);
    assignCandidates(safeguardId, jevId);

    wireMock.stubFor(WireMock.post(urlEqualTo("/api/v1/chat/completions"))
        .willReturn(aResponse().withStatus(500).withBody("{\"error\":\"Groq unavailable\"}")));

    stubJevModerationDecision("THREAT", 0.96);

    String key = newKey("sg-fail");
    JsonNode verdict = decide(key, "amenaza " + UUID.randomUUID());

    assertThat(verdict.get("decision").asText()).isEqualTo("BLOCK");
    assertThat(verdict.get("severity").asText()).isEqualTo("HIGH");
    assertThat(verdict.get("category").asText()).isEqualTo("THREAT");

    wireMock.verify(postRequestedFor(urlEqualTo("/api/v1/chat/completions")));
    wireMock.verify(postRequestedFor(urlEqualTo("/api/alpha/decisions")));
  }

  // AC-11: con Jev principal y Omni respaldo, Jev exitoso no invoca a Omni.
  @Test
  void ac11_jevPrincipalWithOmniBackup_jevSuccessDoesNotCallOmni() throws Exception {
    UUID jevId = registerCredentialAndModel(JEV_MODEL);
    UUID omniId = registerCredentialAndModel(OMNI_MODEL);
    assignCandidates(jevId, omniId);

    stubJevModerationDecision("THREAT", 0.95);

    String key = newKey("jev-ok");
    JsonNode verdict = decide(key, "amenaza " + UUID.randomUUID());

    assertThat(verdict.get("decision").asText()).isEqualTo("BLOCK");
    assertThat(verdict.get("severity").asText()).isEqualTo("HIGH");
    assertThat(verdict.get("category").asText()).isEqualTo("THREAT");

    wireMock.verify(postRequestedFor(urlEqualTo("/api/alpha/decisions")));
    wireMock.verify(0, postRequestedFor(urlEqualTo("/api/v1/moderations")));
  }

  // AC-11: con Jev principal y Omni respaldo, fallo 500 de Jev deriva
  // a Omni.
  @Test
  void ac11_jevPrincipalWithOmniBackup_jevFailureFallsBackToOmni() throws Exception {
    UUID jevId = registerCredentialAndModel(JEV_MODEL);
    UUID omniId = registerCredentialAndModel(OMNI_MODEL);
    assignCandidates(jevId, omniId);

    wireMock.stubFor(WireMock.post(urlEqualTo("/api/alpha/decisions"))
        .willReturn(aResponse().withStatus(500).withBody("{\"error\":\"Jev down\"}")));

    wireMock.stubFor(WireMock.post(urlEqualTo("/api/v1/moderations"))
        .willReturn(aResponse()
            .withHeader("Content-Type", "application/json")
            .withBody("""
                {
                  "id": "modr-123",
                  "model": "omni-moderation-latest",
                  "results": [
                    {
                      "flagged": true,
                      "categories": {
                        "harassment": true,
                        "harassment/threatening": false,
                        "hate": false,
                        "hate/threatening": false,
                        "violence": false
                      },
                      "category_scores": {
                        "harassment": 0.95,
                        "harassment/threatening": 0.01,
                        "hate": 0.01,
                        "hate/threatening": 0.01,
                        "violence": 0.01
                      }
                    }
                  ]
                }
                """)));

    String key = newKey("jev-fail");
    JsonNode verdict = decide(key, "acoso " + UUID.randomUUID());

    assertThat(verdict.get("decision").asText()).isEqualTo("BLOCK");
    assertThat(verdict.get("severity").asText()).isIn("HIGH", "MEDIUM");

    wireMock.verify(postRequestedFor(urlEqualTo("/api/alpha/decisions")));
    wireMock.verify(postRequestedFor(urlEqualTo("/api/v1/moderations")));
  }

  // AC-11: las categorías de Jev se evalúan exhaustivamente contra el
  // mapa de severidad configurado en application.yml para jev.
  @ParameterizedTest
  @CsvSource({
      "THREAT, BLOCK, HIGH, THREAT",
      "COERCION, BLOCK, HIGH, THREAT",
      "DOXXING, BLOCK, HIGH, HARASSMENT",
      "SELF_HARM, BLOCK, HIGH, SELF_HARM",
      "HATE, BLOCK, HIGH, OFFENSIVE",
      "SEXUAL, BLOCK, MEDIUM, SEXUAL",
      "HARASSMENT, BLOCK, MEDIUM, HARASSMENT",
      "INSULT, BLOCK, MEDIUM, OFFENSIVE",
      "none, ALLOW, LOW, NONE"
  })
  void ac11_jevCategoriesPassThroughJevSeverityMap(
      String category, String expectedDecision, String expectedSeverity, String expectedCategory) throws Exception {
    UUID jevId = registerCredentialAndModel(JEV_MODEL);
    assignCandidates(jevId, null);

    stubJevModerationDecision(category, "none".equals(category) ? 0.99 : 0.92);

    String key = newKey("jev-map-" + category);
    JsonNode verdict = decide(key, "texto de prueba " + category + " " + UUID.randomUUID());

    assertThat(verdict.get("decision").asText()).isEqualTo(expectedDecision);
    assertThat(verdict.get("severity").asText()).isEqualTo(expectedSeverity);
    if (!"none".equals(category)) {
      assertThat(verdict.get("category").asText()).isEqualTo(expectedCategory);
    }
  }

  // -------------------------------------------------------------------------------- helpers

  private void stubJevModerationDecision(String choice, double confidence) {
    wireMock.stubFor(WireMock.post(urlEqualTo("/api/alpha/decisions"))
        .willReturn(aResponse()
            .withHeader("Content-Type", "application/json")
            .withBody("""
                {
                  "answers": {
                    "moderation": {
                      "type": "choice",
                      "choice": "%s",
                      "confidence": %s
                    }
                  },
                  "usage": {
                    "input_tokens": 50,
                    "output_tokens": 6
                  }
                }
                """.formatted(choice, confidence))));
  }

  private UUID registerCredentialAndModel(String modelId) throws Exception {
    String credential = body(mvc.perform(asHumanAdmin(post("/api/llm/admin/provider-credentials").content(
            "{\"provider_key\":\"fake\",\"display_name\":\"Moderación " + UUID.randomUUID()
                + "\",\"configuration\":{},\"secrets\":{\"apiKey\":\"test-secret-key-12345\"}}")))
        .andExpect(status().isOk()))
        .path("id").asText();
    jdbc.update("update llm.provider_credentials set public_configuration=jsonb_build_object('baseUrl', ?)"
        + " where id=?", baseUrl, UUID.fromString(credential));
    return UUID.fromString(body(mvc.perform(asHumanAdmin(post(
            "/api/llm/admin/provider-credentials/" + credential + "/models").content(
            "{\"model_id\":\"" + modelId + "\"}")))
        .andExpect(status().isOk()))
        .path("id").asText());
  }

  private void assignCandidates(UUID principalId, UUID backupId) throws Exception {
    String backupsJson = backupId != null
        ? "[{\"model_deployment_id\":\"" + backupId + "\",\"priority\":1}]"
        : "[]";
    mvc.perform(asHumanAdmin(put(CANDIDATES).content(
        "{\"principal_model_deployment_id\":\"" + principalId + "\",\"backups\":" + backupsJson + "}")))
        .andExpect(status().isOk());
    assigned.refresh();
  }

  private JsonNode decide(String key, String candidate) throws Exception {
    String body = """
        { "idempotency_key": "%s", "course_cohort_id": "%s", "sender_id": "alumno-1",
          "candidate": "%s",
          "context": [ { "position": -1, "sender_id": "alumno-2", "text": "hola" } ] }
        """.formatted(key, UUID.randomUUID(), candidate);
    String response = mvc.perform(asChat(post(DECISIONS)).content(body))
        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    return json.readTree(response);
  }

  private static String newKey(String prefix) {
    return "it-jev-mod-" + prefix + "-" + UUID.randomUUID();
  }

  protected static MockHttpServletRequestBuilder asHumanAdmin(MockHttpServletRequestBuilder request) {
    return AbstractIntegrationIT.asHumanAdmin(request)
        .header("Idempotency-Key", UUID.randomUUID().toString());
  }

  private static MockHttpServletRequestBuilder asChat(MockHttpServletRequestBuilder request) {
    return request
        .header("X-Principal-Type", "service")
        .header("X-Service-Id", "chat-service")
        .header("X-Service-Scopes", "llm.moderation.decide")
        .contentType(MediaType.APPLICATION_JSON);
  }

  private record BackupRecord(int priority, UUID deploymentId) { }
}
