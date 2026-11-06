package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentEnablementPort;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("LLM-S18-H01 #4050 — Habilitación del agente por curso")
class AgentEnablementServiceTest {

  private static final UUID ENABLED = UUID.randomUUID();
  private static final UUID OTHER = UUID.randomUUID();

  @Test
  @DisplayName("Modo all (por defecto): un curso sin configuración queda atendido")
  void allModeEnablesACourseWithoutSetting() {
    AgentEnablementService service = new AgentEnablementService(course -> false, "all");
    assertThat(service.isEnabled(OTHER)).isTrue();
    assertThat(service.setting(OTHER).enabled()).isTrue();
    assertThat(new AgentEnablementService(course -> false, null).isEnabled(OTHER)).isTrue();
    assertThat(service.isEnabled(null)).isTrue();
  }

  @Test
  @DisplayName("Modo all: el docente apaga el agente de su curso y lo vuelve a prender")
  void allModeHonorsTheTeacherSwitch() {
    Map<UUID, AgentEnablementPort.Setting> saved = new HashMap<>();
    AgentEnablementService service = new AgentEnablementService(new AgentEnablementPort() {
      @Override
      public boolean isEnabled(UUID courseCohortId) {
        throw new AssertionError("en modo all se lee la configuración guardada");
      }

      @Override
      public Optional<Setting> setting(UUID courseCohortId) {
        return Optional.ofNullable(saved.get(courseCohortId));
      }

      @Override
      public void save(UUID courseCohortId, boolean enabled, String updatedBy) {
        saved.put(courseCohortId, new Setting(enabled, OffsetDateTime.now(), updatedBy));
      }
    }, "all");

    var off = service.change(ENABLED, false, UUID.randomUUID());

    assertThat(off.enabled()).isFalse();
    assertThat(service.isEnabled(ENABLED)).isFalse();
    assertThat(service.isEnabled(OTHER)).isTrue();

    service.change(ENABLED, true, UUID.randomUUID());

    assertThat(service.isEnabled(ENABLED)).isTrue();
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

  @Test
  @DisplayName("Chat 1 a 1: con las menciones apagadas el agente no atiende el canal ni los foros")
  void mentionsFollowTheSwitchAndTheCourse() {
    assertThat(new AgentEnablementService(course -> false, "all", false).mentionsEnabled(OTHER)).isFalse();
    assertThat(new AgentEnablementService(course -> false, "all", true).mentionsEnabled(OTHER)).isTrue();
    assertThat(new AgentEnablementService(course -> false, "per-course", true).mentionsEnabled(OTHER)).isFalse();
    assertThat(new AgentEnablementService(course -> false, "all", false).isEnabled(OTHER)).isTrue();
  }
}
