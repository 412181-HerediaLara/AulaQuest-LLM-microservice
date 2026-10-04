package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseAgentSettingsRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.ResultActions;

/**
 * LLM-S18-H01 #4050 con Postgres real (V64) y {@code llm.agent.enablement-mode=per-course}: un
 * curso sin el agente habilitado se ignora con 204 sin llamar al modelo.
 */
@TestPropertySource(properties = "llm.agent.enablement-mode=per-course")
@DisplayName("LLM-S18-H01 #4050 — Un curso sin el agente habilitado se ignora")
class AgentCourseEnablementIT extends AbstractIntegrationIT {

  @Autowired CourseAgentSettingsRepository settings;
  @Autowired GatewayBudget budget;

  private ResultActions mention(UUID cohort) throws Exception {
    String body =
        json.writeValueAsString(
            Map.of(
                "messageId", "msg-" + UUID.randomUUID(),
                "cohortId", cohort.toString(),
                "threadId", "thread-" + UUID.randomUUID(),
                "senderRole", "student",
                "studentId", "alumno-" + UUID.randomUUID(),
                "text", "@agente ¿qué es un puntero?"));
    return mvc.perform(
        post("/api/llm/v1/agent/mentions")
            .header("X-Principal-Type", "service")
            .header("X-Service-Id", "chat-service")
            .header("X-Service-Scopes", "llm.agent.mention")
            .contentType(MediaType.APPLICATION_JSON)
            .content(body));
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
