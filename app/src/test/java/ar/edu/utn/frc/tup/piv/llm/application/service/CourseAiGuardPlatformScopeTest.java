package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseCalibrationPermissionPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.platform.PlatformAiProperties;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import org.junit.jupiter.api.Test;

/** El alcance de plataforma sigue el flag llm.platform-ai y nunca consulta a Cursos. */
class CourseAiGuardPlatformScopeTest {
  private ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext.Binding institutionalOwner;

  @org.junit.jupiter.api.BeforeEach
  void bindInstitutionalOwner() {
    institutionalOwner = new ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext()
        .bindOrganization(TestOrganization.ID);
  }

  @org.junit.jupiter.api.AfterEach
  void unbindInstitutionalOwner() {
    institutionalOwner.close();
  }

  private final CourseAiModePort modes = mock(CourseAiModePort.class);
  private final CourseCalibrationPermissionPort permissions = mock(CourseCalibrationPermissionPort.class);

  private CourseAiGuard guard(boolean enabled) {
    var properties = new PlatformAiProperties();
    properties.setEnabled(enabled);
    return new CourseAiGuard(modes, permissions, null, null, properties);
  }

  @Test
  void withThePlatformFlagOnTheScopeIsAiEnabledAndCalibrationIsAllowed() {
    var guard = guard(true);

    assertThat(guard.modeOf(TestOrganization.ID)).isEqualTo(CourseAiMode.AI_ENABLED);
    assertThat(guard.calibrationPermission(TestOrganization.ID)).isEqualTo(CalibrationPermission.ALLOWED);
    verifyNoInteractions(modes, permissions);
  }

  @Test
  void withThePlatformFlagOffTheScopeIsNoAiAndCalibrationIsDenied() {
    var guard = guard(false);

    assertThat(guard.modeOf(TestOrganization.ID)).isEqualTo(CourseAiMode.NO_AI);
    assertThat(guard.calibrationPermission(TestOrganization.ID)).isEqualTo(CalibrationPermission.DENIED);
    verifyNoInteractions(modes, permissions);
  }

  @Test
  void withoutPlatformPropertiesTheScopeNeverSpends() {
    var guard = new CourseAiGuard(modes, permissions, null, null);

    assertThat(guard.modeOf(TestOrganization.ID)).isEqualTo(CourseAiMode.NO_AI);
    assertThat(guard.calibrationPermission(TestOrganization.ID)).isEqualTo(CalibrationPermission.DENIED);
  }
}
