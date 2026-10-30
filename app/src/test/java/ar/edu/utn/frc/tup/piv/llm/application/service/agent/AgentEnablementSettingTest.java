package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentEnablementPort;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** El switch del agente por curso (2026-10-22): por defecto apagado en modo
 * per-course, y el docente lo prende o lo apaga. */
class AgentEnablementSettingTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID TEACHER = UUID.randomUUID();

  /** Habilitación en memoria. */
  private static final class InMemory implements AgentEnablementPort {
    private final Map<UUID, Setting> rows = new HashMap<>();

    @Override
    public boolean isEnabled(UUID courseCohortId) {
      return rows.containsKey(courseCohortId) && rows.get(courseCohortId).enabled();
    }

    @Override
    public Optional<Setting> setting(UUID courseCohortId) {
      return Optional.ofNullable(rows.get(courseCohortId));
    }

    @Override
    public void save(UUID courseCohortId, boolean enabled, String updatedBy) {
      rows.put(courseCohortId, new Setting(enabled, OffsetDateTime.now(), updatedBy));
    }
  }

  @Test
  void perCourseStartsOffAndTheTeacherTurnsItOn() {
    var service = new AgentEnablementService(new InMemory(), "per-course");
    assertThat(service.setting(COURSE).enabled()).isFalse();
    assertThat(service.setting(COURSE).updatedBy()).isNull();

    var saved = service.change(COURSE, true, TEACHER);

    assertThat(saved.enabled()).isTrue();
    assertThat(saved.updatedBy()).isEqualTo(TEACHER.toString());
    assertThat(service.isEnabled(COURSE)).isTrue();
  }

  @Test
  void inAllModeStartsOnAndTheTeacherCanTurnItOff() {
    var port = new InMemory();
    var service = new AgentEnablementService(port, "all");
    assertThat(service.setting(COURSE).enabled()).isTrue();
    assertThat(service.isEnabled(COURSE)).isTrue();

    var saved = service.change(COURSE, false, TEACHER);

    assertThat(saved.enabled()).isFalse();
    assertThat(service.setting(COURSE).enabled()).isFalse();
    assertThat(service.isEnabled(COURSE)).isFalse();
  }

  @Test
  void aPortThatCannotSaveSaysSo() {
    AgentEnablementPort readOnly = course -> true;
    var service = new AgentEnablementService(readOnly, "per-course");

    assertThat(service.setting(COURSE).enabled()).isFalse();
    assertThatThrownBy(() -> service.change(COURSE, true, TEACHER))
        .isInstanceOf(UnsupportedOperationException.class);
  }

  @Test
  void withoutThePropertyTheModeFallsBackToAllLikeTheYaml() {
    var service = new AgentEnablementService(new InMemory(), null);

    assertThat(service.setting(COURSE).enabled()).isTrue();
    assertThat(service.isEnabled(COURSE)).isTrue();
  }
}
