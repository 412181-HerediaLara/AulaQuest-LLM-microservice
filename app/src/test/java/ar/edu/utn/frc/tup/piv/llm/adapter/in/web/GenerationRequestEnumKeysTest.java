package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GeneratorGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.generator.GenerationRequestService;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayIdentityFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.Difficulty;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationFixtures;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionType;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * Las claves de los porcentajes del pedido llegan en mayúscula o en snake_case:
 * el front compartido convierte todas las claves a snake_case.
 */
class GenerationRequestEnumKeysTest {
  private static final String TRUSTED = "admin-service";
  private static final String SCOPE = "llm.generator.manage";
  private static final String KEY = "6f9619ff-8b86-d011-b42d-00c04fc964ff";
  private static final String DOCUMENTS =
      "\"documents\":[{\"document_id\":\"11111111-1111-1111-1111-111111111111\"}]";

  private final GenerationRequestService service = mock(GenerationRequestService.class);
  private final CourseAuthorization courses = mock(CourseAuthorization.class);
  private final UUID course = UUID.randomUUID();
  private final String base = "/api/llm/v1/courses/" + course + "/generation-requests";
  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    var controller =
        new GenerationRequestController(
            service, new GeneratorGatewayAuthorization(TRUSTED, SCOPE), courses, "/api/llm");
    mvc =
        MockMvcBuilders.standaloneSetup(controller)
            .setControllerAdvice(new ApiExceptionHandler())
            .addPlaceholderValue("app.api.private-path", "/api/llm")
            .addFilters(new GatewayIdentityFilter())
            .build();
    when(service.request(any(), any(), any(), any()))
        .thenReturn(
            new GenerationRequestService.Accepted(
                GenerationFixtures.request(GenerationStatus.PENDING, 0), true));
  }

  @AfterEach
  void clearContext() {
    SecurityContextHolder.clearContext();
  }

  private MockHttpServletRequestBuilder asTeacher(String percentages) {
    return post(base)
        .header("X-Principal-Type", "service")
        .header("X-Service-Id", TRUSTED)
        .header("X-Service-Scopes", SCOPE)
        .header("X-Delegated-User", UUID.randomUUID().toString())
        .header("X-Request-Id", "req-1")
        .header("Idempotency-Key", KEY)
        .contentType(MediaType.APPLICATION_JSON)
        .content("{\"kind\":\"THEORY\",\"total_questions\":10," + percentages + "," + DOCUMENTS + "}");
  }

  @Test
  void snakeCaseKeysAreAcceptedAndReachTheServiceAsEnums() throws Exception {
    mvc.perform(
            asTeacher(
                "\"type_percent\":{\"multiple_choice\":50,\"true_false\":20,\"short_answer\":10,"
                    + "\"open_answer\":20},\"difficulty_percent\":{\"easy\":30,\"medium\":50,\"hard\":20}"))
        .andExpect(status().isAccepted());

    verify(service)
        .request(
            eq(course),
            argThat(
                command ->
                    command.typePercent().size() == 4
                        && command.typePercent().get(QuestionType.MULTIPLE_CHOICE) == 50
                        && command.typePercent().get(QuestionType.SHORT_ANSWER) == 10
                        && command.difficultyPercent().get(Difficulty.MEDIUM) == 50),
            any(),
            any());
  }

  @Test
  void upperCaseKeysKeepWorking() throws Exception {
    mvc.perform(
            asTeacher(
                "\"type_percent\":{\"MULTIPLE_CHOICE\":100},\"difficulty_percent\":{\"EASY\":100}"))
        .andExpect(status().isAccepted());
  }

  @Test
  void aMixOfBothFormsIsAccepted() throws Exception {
    mvc.perform(
            asTeacher(
                "\"type_percent\":{\"MULTIPLE_CHOICE\":50,\"true_false\":50},"
                    + "\"difficulty_percent\":{\"Medium\":100}"))
        .andExpect(status().isAccepted());
  }

  @Test
  void anUnknownKeyIsRejected() throws Exception {
    mvc.perform(
            asTeacher(
                "\"type_percent\":{\"multiple_choises\":100},\"difficulty_percent\":{\"easy\":100}"))
        .andExpect(status().isBadRequest());

    verify(service, never()).request(any(), any(), any(), any());
  }

  @Test
  void theSameKeyInBothFormsIsRejectedInsteadOfLosingAValue() throws Exception {
    mvc.perform(
            asTeacher(
                "\"type_percent\":{\"MULTIPLE_CHOICE\":50,\"multiple_choice\":50},"
                    + "\"difficulty_percent\":{\"easy\":100}"))
        .andExpect(status().isBadRequest());

    verify(service, never()).request(any(), any(), any(), any());
  }

  @Test
  void aPercentageThatIsNotANumberIsRejected() throws Exception {
    mvc.perform(
            asTeacher(
                "\"type_percent\":{\"multiple_choice\":\"mucho\"},\"difficulty_percent\":{\"easy\":100}"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void aNullPercentageIsRejectedInsteadOfFailingLater() throws Exception {
    mvc.perform(
            asTeacher(
                "\"type_percent\":{\"multiple_choice\":100},\"difficulty_percent\":{\"EASY\":null}"))
        .andExpect(status().isBadRequest());

    verify(service, never()).request(any(), any(), any(), any());
  }

  @Test
  void aPercentageMapThatIsNotAnObjectIsRejected() throws Exception {
    mvc.perform(asTeacher("\"type_percent\":[1,2],\"difficulty_percent\":{\"easy\":100}"))
        .andExpect(status().isBadRequest());
  }
}
