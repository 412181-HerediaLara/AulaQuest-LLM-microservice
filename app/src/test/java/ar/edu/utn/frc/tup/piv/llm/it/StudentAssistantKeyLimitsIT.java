package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import ar.edu.utn.frc.tup.piv.llm.application.service.ProviderCredentialAdminService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ProviderCredentialAdminService.ConnectionResult;
import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

/** Formato de la key, límite de pruebas y altas por hora, y suspensión por fallas seguidas de la key
 * propia del alumno (BYOK). Todo se corta antes de llamar al proveedor, que acá es una prueba de
 * conexión simulada. */
@Transactional
@org.springframework.test.context.TestPropertySource(properties = "llm.student-keys.admitted-providers=openai,gemini")
class StudentAssistantKeyLimitsIT extends AbstractIntegrationIT {
  private static final String ROUTE = "/api/llm/me/assistant-key";
  private static final String OPENAI_KEY = "sk-test-LIMITSECRET-1234567890abcdef";
  private static final String CONSENT = "byok-v1";

  @MockitoSpyBean private ProviderCredentialAdminService connection;

  private final UUID ana = UUID.randomUUID();
  private final UUID beto = UUID.randomUUID();

  @BeforeEach
  void providerAccepts() {
    ByokCatalogSeed.openAiAndGemini(jdbc, TEACHER);
    ByokCatalogSeed.enableStudentKeys(jdbc, TestOrganization.ID);
    doReturn(new ConnectionResult(12, List.of())).when(connection).testConnection(anyString(), anyMap(), anyMap());
  }

  private MockHttpServletResponse call(UUID user, MockHttpServletRequestBuilder request) throws Exception {
    return mvc.perform(GatewayHeaders.humanAs(user, "STUDENT").apply(request)
        .header("X-Organization-Id", TestOrganization.ID.toString()).contentType(MediaType.APPLICATION_JSON))
        .andReturn().getResponse();
  }

  private static String save(String key) {
    return "{\"api_key\":\"" + key + "\",\"consent_version\":\"" + CONSENT + "\",\"consent_accepted\":true}";
  }

  private static String keyBody(String key) {
    return "{\"api_key\":\"" + key + "\"}";
  }

  private void providerWasNotCalled() {
    verify(connection, never()).testConnection(anyString(), anyMap(), anyMap());
  }

  private JsonNode problem(MockHttpServletResponse response, int status) throws Exception {
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
    assertThat(response.getContentAsString()).doesNotContain(OPENAI_KEY);
    return json.readTree(response.getContentAsString());
  }

  @Test
  void aKeyWithTheWrongPrefixIsRejectedBeforeCallingTheProvider() throws Exception {
    for (String key : List.of("AIza-test-LIMITSECRET-1234567890abcdef", "xx-test-LIMITSECRET-1234567890abcdef")) {
      JsonNode saved = problem(call(ana, put(ROUTE + "/openai").content(save(key))), 422);
      JsonNode tested = problem(call(ana, post(ROUTE + "/openai/connection-test").content(keyBody(key))), 422);

      for (JsonNode body : List.of(saved, tested)) {
        assertThat(body.get("code").asText()).isEqualTo("VALIDATION_ERROR");
        assertThat(body.get("errors")).hasSize(1);
        assertThat(body.get("errors").get(0).get("field").asText()).isEqualTo("api_key");
        assertThat(body.get("errors").get(0).get("code").asText()).isEqualTo("STUDENT_KEY_FORMAT");
      }
    }
    providerWasNotCalled();
    // Los formatos de key de Gemini cambian: no se valida por prefijo, solo largo y caracteres.
    assertThat(call(ana, put(ROUTE + "/gemini").content(save(OPENAI_KEY))).getStatus()).isEqualTo(200);
  }

  @Test
  void aKeyThatIsTooShortTooLongOrHasSpacesIsRejectedBeforeCallingTheProvider() throws Exception {
    String tooLong = "sk-" + "a".repeat(254);
    for (String key : List.of("sk-short", tooLong, "sk-test-LIMIT SECRET-1234567890abcdef", " " + OPENAI_KEY)) {
      JsonNode saved = problem(call(ana, put(ROUTE + "/openai").content(save(key))), 422);

      assertThat(saved.get("errors").get(0).get("field").asText()).isEqualTo("api_key");
      assertThat(saved.get("errors").get(0).get("code").asText()).isIn("STUDENT_KEY_LENGTH", "STUDENT_KEY_FORMAT");
      problem(call(ana, post(ROUTE + "/openai/connection-test").content(keyBody(key))), 422);
    }
    JsonNode both = problem(call(ana, put(ROUTE + "/openai").content(save("short"))), 422);
    assertThat(both.get("errors")).extracting(error -> error.get("code").asText())
        .containsExactlyInAnyOrder("STUDENT_KEY_FORMAT", "STUDENT_KEY_LENGTH");
    assertThat(problem(call(ana, put(ROUTE + "/openai").content(save("sk-short"))), 422)
        .get("errors").get(0).get("code").asText()).isEqualTo("STUDENT_KEY_LENGTH");
    providerWasNotCalled();
  }

  @Test
  void theFormatIsCheckedAfterTheConsentAndBeforeTheLimit() throws Exception {
    String noConsent = "{\"api_key\":\"short\"}";
    JsonNode consent = problem(call(ana, put(ROUTE + "/openai").content(noConsent)), 422);
    assertThat(consent.get("reason").asText()).isEqualTo("STUDENT_KEY_CONSENT_REQUIRED");
    for (int attempt = 0; attempt < 8; attempt++) {
      problem(call(ana, put(ROUTE + "/openai").content(save("short"))), 422);
    }

    assertThat(jdbc.queryForObject("select count(*) from llm.student_key_action_count where student_id = ?",
        Integer.class, ana)).isZero();
  }

  @Test
  void theEleventhConnectionTestInTheHourIsRateLimitedWithoutCallingTheProvider() throws Exception {
    for (int attempt = 1; attempt <= 10; attempt++) {
      assertThat(call(ana, post(ROUTE + "/openai/connection-test").content(keyBody(OPENAI_KEY))).getStatus())
          .isEqualTo(200);
    }

    MockHttpServletResponse limited = call(ana, post(ROUTE + "/openai/connection-test").content(keyBody(OPENAI_KEY)));

    JsonNode body = problem(limited, 429);
    assertThat(body.get("code").asText()).isEqualTo("LLM_STUDENT_KEY_RATE_LIMITED");
    assertThat(body.get("action").asText()).isEqualTo("CONNECTION_TEST");
    assertThat(body.get("retry_after").asLong()).isBetween(1L, 3600L);
    assertThat(Long.parseLong(limited.getHeader("Retry-After"))).isEqualTo(body.get("retry_after").asLong());
    org.mockito.Mockito.verify(connection, org.mockito.Mockito.times(10)).testConnection(anyString(), anyMap(), anyMap());
    assertThat(call(beto, post(ROUTE + "/openai/connection-test").content(keyBody(OPENAI_KEY))).getStatus())
        .isEqualTo(200);
  }

  @Test
  void theSixthSaveInTheHourIsRateLimitedAndTheTestsAreCountedApart() throws Exception {
    for (int attempt = 1; attempt <= 5; attempt++) {
      assertThat(call(ana, put(ROUTE + "/openai").content(save(OPENAI_KEY))).getStatus()).isEqualTo(200);
    }

    MockHttpServletResponse limited = call(ana, put(ROUTE + "/openai").content(save(OPENAI_KEY)));

    JsonNode body = problem(limited, 429);
    assertThat(body.get("code").asText()).isEqualTo("LLM_STUDENT_KEY_RATE_LIMITED");
    assertThat(body.get("action").asText()).isEqualTo("SAVE");
    assertThat(limited.getHeader("Retry-After")).isNotBlank();
    org.mockito.Mockito.verify(connection, org.mockito.Mockito.times(5)).testConnection(anyString(), anyMap(), anyMap());
    assertThat(call(ana, post(ROUTE + "/openai/connection-test")).getStatus()).isEqualTo(200);
    assertThat(jdbc.queryForObject("select count from llm.student_key_action_count where student_id = ?"
        + " and action = 'SAVE'", Integer.class, ana)).isEqualTo(5);
  }

  @Test
  void theConnectionTestOfAStoredKeyCountsAgainstTheSameLimit() throws Exception {
    assertThat(call(ana, put(ROUTE + "/openai").content(save(OPENAI_KEY))).getStatus()).isEqualTo(200);
    for (int attempt = 1; attempt <= 10; attempt++) {
      assertThat(call(ana, post(ROUTE + "/openai/connection-test")).getStatus()).isEqualTo(200);
    }

    JsonNode body = problem(call(ana, post(ROUTE + "/openai/connection-test")), 429);

    assertThat(body.get("action").asText()).isEqualTo("CONNECTION_TEST");
  }

  @Test
  void aTestOfAMissingKeyIsNotFoundAndDoesNotUseUpTheLimit() throws Exception {
    for (int attempt = 1; attempt <= 11; attempt++) {
      assertThat(call(ana, post(ROUTE + "/openai/connection-test")).getStatus()).isEqualTo(404);
    }

    assertThat(jdbc.queryForObject("select count(*) from llm.student_key_action_count where student_id = ?",
        Integer.class, ana)).isZero();
  }
}
