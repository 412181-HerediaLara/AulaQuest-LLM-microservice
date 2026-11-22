package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Glosario del docente por HTTP: 200 en cada idioma, 400 con ProblemDetail si el idioma no existe y 403 para
 * quien no puede leer la calibración. */
class CalibrationGlossaryIT extends AbstractIntegrationIT {

  private static final String GLOSSARY = "/api/llm/calibration-glossary";

  private static MockHttpServletRequestBuilder withRequestId(MockHttpServletRequestBuilder request) {
    return request.header("X-Request-Id", UUID.randomUUID().toString());
  }

  private JsonNode ok(String query) throws Exception {
    return json.readTree(mvc.perform(withRequestId(humanTeacher(get(GLOSSARY + query))))
        .andExpect(status().isOk())
        .andReturn().getResponse().getContentAsByteArray());
  }

  @Test
  void theTeacherReadsTheGlossaryInSpanishByDefault() throws Exception {
    JsonNode body = ok("");

    assertThat(body.get("lang").asText()).isEqualTo("es");
    assertThat(body.get("terms")).isNotEmpty();
    assertThat(body.get("terms").get(0).get("id").asText()).isNotBlank();
    assertThat(body.get("terms").get(0).get("brief").asText()).hasSizeLessThanOrEqualTo(110);
  }

  @Test
  void eachSupportedLanguageAnswersItsOwnTexts() throws Exception {
    JsonNode es = ok("?lang=es");
    JsonNode en = ok("?lang=en");
    JsonNode pt = ok("?lang=pt");

    assertThat(en.get("lang").asText()).isEqualTo("en");
    assertThat(pt.get("lang").asText()).isEqualTo("pt");
    assertThat(en.get("terms")).hasSameSizeAs(es.get("terms"));
    assertThat(pt.get("terms")).hasSameSizeAs(es.get("terms"));
    assertThat(en.get("terms").get(0).get("id").asText()).isEqualTo(es.get("terms").get(0).get("id").asText());
    assertThat(en.get("terms").get(0).get("name").asText()).isNotEqualTo(es.get("terms").get(0).get("name").asText());
  }

  @Test
  void anInvalidLanguageIsAProblemDetailWithStatus400() throws Exception {
    byte[] body = mvc.perform(withRequestId(humanTeacher(get(GLOSSARY + "?lang=fr"))))
        .andExpect(status().isBadRequest())
        .andReturn().getResponse().getContentAsByteArray();

    JsonNode problem = json.readTree(body);
    assertThat(problem.get("status").asInt()).isEqualTo(400);
    assertThat(problem.get("code").asText()).isEqualTo("VALIDATION_ERROR");
    assertThat(problem.get("errors").get(0).get("field").asText()).isEqualTo("lang");
  }

  @Test
  void aStudentCannotReadTheGlossary() throws Exception {
    IntegrationIdentityStubState.reset();
    mvc.perform(withRequestId(GatewayHeaders.humanAs(UUID.randomUUID(), "STUDENT").apply(get(GLOSSARY))))
        .andExpect(status().isForbidden());
  }
}
