package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.functiongate.FunctionModePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentKeySettingsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentKeySettingsPort.Settings;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.FunctionMode;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class StudentKeySettingsServiceTest {
  private static final UUID ORG = UUID.randomUUID();
  private static final UUID ADMIN = UUID.randomUUID();
  private static final Instant NOW = Instant.parse("2026-11-19T12:00:00Z");
  private static final Instant BEFORE = NOW.minusSeconds(600);

  private final StudentKeySettingsPort port = mock(StudentKeySettingsPort.class);
  private final FunctionModePort modes = mock(FunctionModePort.class);
  private StudentKeySettingsService service;

  @BeforeEach
  void wire() {
    when(modes.find(ORG, ModelFunction.CODE_AGENT)).thenReturn(Optional.empty());
    service = new StudentKeySettingsService(port, modes, Clock.fixed(NOW, ZoneOffset.UTC));
  }

  private void codeAgent(FunctionMode mode) {
    when(modes.find(ORG, ModelFunction.CODE_AGENT))
        .thenReturn(Optional.of(new FunctionModePort.Entry(ModelFunction.CODE_AGENT, mode, ADMIN, BEFORE)));
  }

  @Test
  void noRowIsDisabledAndUnlocked() {
    when(port.find(ORG)).thenReturn(Optional.empty());

    assertThat(service.current(ORG))
        .isEqualTo(new StudentKeySettingsService.State(false, false, null, null, null, null));
    assertThat(service.studentKeysOn(ORG)).isFalse();
    verify(port, never()).save(any());
  }

  @Test
  void enablesWithCodeAgentInOrganization() {
    codeAgent(FunctionMode.ORGANIZATION);
    when(port.find(ORG)).thenReturn(Optional.empty());

    StudentKeySettingsService.State state = service.setEnabled(ORG, true, ADMIN);

    assertThat(state.enabled()).isTrue();
    assertThat(state.disabledReason()).isNull();
    ArgumentCaptor<Settings> saved = ArgumentCaptor.forClass(Settings.class);
    verify(port).save(saved.capture());
    assertThat(saved.getValue()).isEqualTo(new Settings(ORG, true, null, ADMIN, NOW));
  }

  @Test
  void enablesWithCodeAgentInTeacherKeyOnly() {
    codeAgent(FunctionMode.TEACHER_KEY_ONLY);
    when(port.find(ORG)).thenReturn(Optional.empty());

    assertThat(service.setEnabled(ORG, true, ADMIN).enabled()).isTrue();
  }

  @Test
  void codeAgentOffDisablesForRealOnFirstRead() {
    codeAgent(FunctionMode.OFF);
    when(port.find(ORG)).thenReturn(Optional.of(new Settings(ORG, true, null, ADMIN, BEFORE)));

    StudentKeySettingsService.State state = service.current(ORG);

    assertThat(state)
        .isEqualTo(new StudentKeySettingsService.State(false, true, StudentKeySettingsService.CODE_AGENT_OFF,
            StudentKeySettingsService.CODE_AGENT_OFF, null, NOW));
    ArgumentCaptor<Settings> saved = ArgumentCaptor.forClass(Settings.class);
    verify(port).save(saved.capture());
    assertThat(saved.getValue())
        .isEqualTo(new Settings(ORG, false, StudentKeySettingsService.CODE_AGENT_OFF, null, NOW));
  }

  @Test
  void lockedRejectsEnablingAndProviderChanges() {
    codeAgent(FunctionMode.OFF);
    when(port.find(ORG)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.setEnabled(ORG, true, ADMIN))
        .isInstanceOfSatisfying(CodedException.class, failure -> {
          assertThat(failure.code()).isEqualTo(StudentKeySettingsService.LOCKED_CODE);
          assertThat(failure.httpStatus()).isEqualTo(409);
        });
    assertThatThrownBy(() -> service.setProvider(ORG, "openai", false, ADMIN))
        .isInstanceOfSatisfying(CodedException.class,
            failure -> assertThat(failure.code()).isEqualTo(StudentKeySettingsService.LOCKED_CODE));
    assertThat(service.setEnabled(ORG, false, ADMIN).enabled()).isFalse();
    verify(port, never()).save(any());
    verify(port, never()).saveProvider(any(), any(), eq(false), any(), any());
  }

  @Test
  void afterCodeAgentReturnsStaysOffUntilEnabled() {
    codeAgent(FunctionMode.ORGANIZATION);
    when(port.find(ORG)).thenReturn(Optional.of(new Settings(ORG, false,
        StudentKeySettingsService.CODE_AGENT_OFF, null, BEFORE)));

    StudentKeySettingsService.State read = service.current(ORG);
    assertThat(read.enabled()).isFalse();
    assertThat(read.locked()).isFalse();
    assertThat(read.disabledReason()).isEqualTo(StudentKeySettingsService.CODE_AGENT_OFF);

    StudentKeySettingsService.State enabled = service.setEnabled(ORG, true, ADMIN);
    assertThat(enabled.enabled()).isTrue();
    assertThat(enabled.disabledReason()).isNull();
    ArgumentCaptor<Settings> saved = ArgumentCaptor.forClass(Settings.class);
    verify(port).save(saved.capture());
    assertThat(saved.getValue()).isEqualTo(new Settings(ORG, true, null, ADMIN, NOW));
  }

  @Test
  void scheduledOffThatIsNotDueDoesNotLock() {
    codeAgent(FunctionMode.ORGANIZATION);
    when(port.find(ORG)).thenReturn(Optional.of(new Settings(ORG, true, null, ADMIN, BEFORE)));

    StudentKeySettingsService.State state = service.current(ORG);

    assertThat(state.enabled()).isTrue();
    assertThat(state.locked()).isFalse();
    verify(port, never()).save(any());
  }
}
