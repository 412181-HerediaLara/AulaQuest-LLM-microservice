package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.OpenAnswerGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.OpenAnswerProperties;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayIdentityFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.PredefinedRubrics;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** Contrato HTTP del catálogo de rúbricas predefinidas tal como llega por el API Gateway. */
class OpenAnswerRubricControllerTest {

  private static final String PATH = "/api/llm/v1/open-answer-rubrics";
  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    var properties = new OpenAnswerProperties(
        "theoretical-challenge-service", "llm.open-answer.grade", 0.7, 0.3, 2, 10);
    var controller = new OpenAnswerRubricController(new OpenAnswerGatewayAuthorization(properties));
    mvc = MockMvcBuilders.standaloneSetup(controller)
        .setControllerAdvice(new ApiExceptionHandler())
        .addPlaceholderValue("app.api.private-path", "/api/llm")
        .addFilters(new GatewayIdentityFilter())
        .build();
  }

  @AfterEach
  void clearContext() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void aTeacherGetsTheCatalogInSnakeCase() throws Exception {
    var fallback = PredefinedRubrics.defaultRubric();

    mvc.perform(asUser(get(PATH), "PROFESSOR"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.rubrics", hasSize(PredefinedRubrics.all().size())))
        .andExpect(jsonPath("$.rubrics[0].id").value(fallback.id()))
        .andExpect(jsonPath("$.rubrics[0].version").value(1))
        .andExpect(jsonPath("$.rubrics[0].title").value(fallback.title()))
        .andExpect(jsonPath("$.rubrics[0].description").value(fallback.description()))
        .andExpect(jsonPath("$.rubrics[0].grading_instructions").value(fallback.gradingInstructions()))
        .andExpect(jsonPath("$.rubrics[0].default").value(true))
        .andExpect(jsonPath("$.rubrics[1].id").value("concept-explanation"))
        .andExpect(jsonPath("$.rubrics[1].default").value(false))
        .andExpect(jsonPath("$.rubrics[0].gradingInstructions").doesNotExist());
  }

  @ParameterizedTest
  @ValueSource(strings = {"GESTOR", "PROFESSOR_READ_ONLY", "TEACHER", "DOCENTE", "ADMIN"})
  void everyTeacherRoleAndAdminCanReadIt(String role) throws Exception {
    mvc.perform(asUser(get(PATH), role)).andExpect(status().isOk());
  }

  @Test
  void aStudentIsForbiddenWithAProblemDetail() throws Exception {
    mvc.perform(asUser(get(PATH), "STUDENT"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.status").value(403))
        .andExpect(jsonPath("$.rubrics").doesNotExist());
  }

  @Test
  void withoutIdentityItIsUnauthorized() throws Exception {
    mvc.perform(get(PATH).header("X-Request-Id", "req-1"))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.status").value(401));
  }

  @Test
  void theTheoreticalServiceDoesNotReadItWithoutATeacher() throws Exception {
    mvc.perform(get(PATH)
            .header("X-Principal-Type", "service")
            .header("X-Service-Id", "theoretical-challenge-service")
            .header("X-Service-Scopes", "llm.open-answer.grade")
            .header("X-Request-Id", "req-1"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.rubrics").doesNotExist());
  }

  private static MockHttpServletRequestBuilder asUser(MockHttpServletRequestBuilder request,
      String role) {
    return request
        .header("X-Principal-Type", "user")
        .header("X-User-Id", UUID.randomUUID().toString())
        .header("X-User-Roles", role)
        .header("X-Request-Id", "req-1")
        .accept(MediaType.APPLICATION_JSON);
  }
}
