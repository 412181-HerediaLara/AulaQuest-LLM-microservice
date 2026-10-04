package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("LLM-S18-H01 #4050 — Habilitación del agente por curso")
class AgentEnablementServiceTest {

  private static final UUID ENABLED = UUID.randomUUID();
  private static final UUID OTHER = UUID.randomUUID();

  @Test
  @DisplayName("Modo all (por defecto): todos los cursos atendidos, sin consultar la base")
  void allModeEnablesEveryCourse() {
    AgentEnablementService service =
        new AgentEnablementService(
            course -> {
              throw new AssertionError("no debería consultar la base en modo all");
            },
            "all");
    assertThat(service.isEnabled(OTHER)).isTrue();
    assertThat(new AgentEnablementService(course -> false, null).isEnabled(OTHER)).isTrue();
  }

  @Test
  @DisplayName("Modo per-course: solo los cursos habilitados")
  void perCourseModeOnlyEnablesConfiguredCourses() {
    AgentEnablementService service =
        new AgentEnablementService(Set.of(ENABLED)::contains, " Per-Course ");
    assertThat(service.isEnabled(ENABLED)).isTrue();
    assertThat(service.isEnabled(OTHER)).isFalse();
    assertThat(service.isEnabled(null)).isFalse();
  }
}
