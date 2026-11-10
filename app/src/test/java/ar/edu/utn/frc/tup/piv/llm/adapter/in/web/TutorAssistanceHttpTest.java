package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.TutorGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.TutorInteractionService;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayIdentityFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.Assistance;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** The assistance fields of {@code POST /tutor/interactions}. */
class TutorAssistanceHttpTest {
  private static final String PATH = "/api/llm/tutor/interactions";
  private static final String TRUSTED = "practical-challenge-service";

  private final TutorInteractionService service = mock(TutorInteractionService.class);
  private final UUID learner = UUID.randomUUID();
  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    when(service.respond(any(), any(), any()))
        .thenReturn(new TutorInteractionService.Response("Pensá.", "completed", null));
    var controller = new TutorInteractionController(
        service, new TutorGatewayAuthorization(TRUSTED, "llm.tutor.interact"));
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

  private MockHttpServletRequestBuilder call(String safetyJson) {
    return post(PATH)
        .header("X-Principal-Type", "service")
        .header("X-Service-Id", TRUSTED)
        .header("X-Service-Scopes", "MS,llm.tutor.interact")
        .header("Idempotency-Key", UUID.randomUUID().toString())
        .contentType(MediaType.APPLICATION_JSON)
        .content("{\"attempt_id\":\"" + UUID.randomUUID() + "\",\"challenge_id\":\"" + UUID.randomUUID()
            + "\",\"course_cohort_id\":\"" + UUID.randomUUID() + "\",\"learner_id\":\"" + learner
            + "\",\"message\":\"hola\",\"risk_level\":\"medium\"" + safetyJson + "}");
  }

  @Test
  void absentAssistanceFieldsReachTheServiceAsTodaysBehaviour() throws Exception {
    mvc.perform(call("")).andExpect(status().isOk()).andExpect(jsonPath("$.state").value("completed"));
    verify(service).respond(
        argThat(req -> req.assistance() == Assistance.SOCRATIC_TUTOR && req.hintStep() == 1), any(), any());
  }

  @Test
  void passesTheAssistanceAndTheRung() throws Exception {
    mvc.perform(call(",\"assistance\":\"SOCRATIC_TUTOR\",\"hint_step\":3")).andExpect(status().isOk());
    verify(service).respond(
        argThat(req -> req.assistance() == Assistance.SOCRATIC_TUTOR && req.hintStep() == 3), any(), any());
  }

  @Test
  void rejectsLevelsTheTutorDoesNotServeAndUnknownOnes() throws Exception {
    for (String level : new String[] {"ASSISTED", "AGENT", "NONE", "socratic_tutor", "x"}) {
      mvc.perform(call(",\"assistance\":\"" + level + "\"")).andExpect(status().isUnprocessableEntity());
    }
    verify(service, never()).respond(any(), any(), any());
  }

  @Test
  void rejectsARungOutsideOneToFour() throws Exception {
    mvc.perform(call(",\"hint_step\":0")).andExpect(status().isUnprocessableEntity());
    mvc.perform(call(",\"hint_step\":5")).andExpect(status().isUnprocessableEntity());
    verify(service, never()).respond(any(), any(), any());
  }
}
