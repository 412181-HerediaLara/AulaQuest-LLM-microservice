package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ApiExceptionHandler;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.AgentMentionController;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.MentionAdmission;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.validation.MentionSenderValidator;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseAgentSettingsRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentEnablementService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentMentionService;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.infrastructure.agent.AgentSelfMentionSanitizer;
import ar.edu.utn.frc.tup.piv.llm.infrastructure.agent.MentionLoopCircuitBreaker;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * LLM-S18-H01 #4050 con Postgres real (V64) en modo {@code per-course}: un curso sin el agente
 * habilitado se ignora con 204 sin llamar al modelo. El controlador se arma con el servicio y el
 * repositorio del contexto compartido, sin {@code @TestPropertySource}: un segundo contexto de
 * Spring en paralelo vuelve inestables los ITs sensibles al tiempo (Us232).
 */
@DisplayName("LLM-S18-H01 #4050 — Un curso sin el agente habilitado se ignora")
class AgentCourseEnablementIT extends AbstractIntegrationIT {

  @Autowired CourseAgentSettingsRepository settings;
  @Autowired GatewayBudget budget;
  @Autowired AgentMentionService agentMentionService;

  private MockMvc perCourse;

  @BeforeEach
  void controladorPorCurso() {
    perCourse =
        MockMvcBuilders.standaloneSetup(
                new AgentMentionController(
                    agentMentionService,
                    new MentionSenderValidator(),
                    new MentionLoopCircuitBreaker(),
                    new AgentSelfMentionSanitizer(),
                    new MentionAdmission(
                        null, new AgentEnablementService(settings, "per-course"), null)))
            .setControllerAdvice(new ApiExceptionHandler())
            .build();
  }

  private ResultActions mention(UUID cohort) throws Exception {
    String body =
        json.writeValueAsString(
            Map.of(
                "message_id", "msg-" + UUID.randomUUID(),
                "cohort_id", cohort.toString(),
                "thread_id", "thread-" + UUID.randomUUID(),
                "sender_role", "student",
                "student_id", "alumno-" + UUID.randomUUID(),
                "text", "@agente ¿qué es un puntero?"));
    return perCourse.perform(
        post("/api/llm/v1/agent/mentions").contentType(MediaType.APPLICATION_JSON).content(body));
  }

  @Test
  @DisplayName("Curso sin fila o deshabilitado: 204 sin invocar al modelo; habilitado: se atiende")
  void onlyEnabledCoursesAreServed() throws Exception {
    UUID sinFila = UUID.randomUUID();
    UUID deshabilitado = UUID.randomUUID();
    UUID habilitado = UUID.randomUUID();
    settings.save(deshabilitado, false, "test");
    settings.save(habilitado, true, "test");
    int llamadas = budget.snapshot(ModelFunction.TUTOR).calls();

    mention(sinFila).andExpect(status().isNoContent());
    mention(deshabilitado).andExpect(status().isNoContent());
    assertThat(budget.snapshot(ModelFunction.TUTOR).calls()).isEqualTo(llamadas);

    // Habilitado y sin material: llega al servicio y se abstiene (200), no se ignora
    mention(habilitado).andExpect(status().isOk());

    settings.save(habilitado, false, "test");
    mention(habilitado).andExpect(status().isNoContent());
  }
}
