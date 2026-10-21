package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationCredential;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseCohortNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Pruebas de la guarda de modo de IA en CalibrationProviderAdapter (AC-13). */
class CalibrationProviderAdapterCourseGuardTest {

  private static final UUID COURSE_ID = UUID.randomUUID();
  private static final UUID KEY_ID = UUID.randomUUID();
  private static final UUID DEPLOYMENT_ID = UUID.randomUUID();

  private final ProviderInvocationGateway gateway = mock(ProviderInvocationGateway.class);
  private final ProviderRegistry registry = mock(ProviderRegistry.class);
  private final ProviderCredentialPort credentials = mock(ProviderCredentialPort.class);
  private final CourseAiModePort modes = mock(CourseAiModePort.class);
  private final CourseAiGuard guard = new CourseAiGuard(modes);

  @BeforeEach
  void setUp() {
    when(credentials.get(KEY_ID))
        .thenReturn(
            Optional.of(
                new ProviderCredentialPort.Credential(
                    new ProviderCredentialPort.CredentialIdentity(
                        KEY_ID, "openai-compatible", "Groq"),
                    new ProviderCredentialPort.CredentialSecrets(
                        null, null, "key", "handle", 1),
                    new ProviderCredentialPort.CredentialStatus(
                        Map.of(), "ACTIVE", Instant.now()))));

    when(gateway.invoke(eq(DEPLOYMENT_ID), any(), any()))
        .thenReturn(new ProviderReply("{\"result\":\"ok\"}", 5, 10, "finish"));
  }

  private CalibrationCredential credential() {
    return new CalibrationCredential(
        new CalibrationCredential.Identity(KEY_ID, "openai-compatible", "Groq"),
        new CalibrationCredential.Secrets(null, null, "key"),
        new CalibrationCredential.Status(Map.of(), "ACTIVE", Instant.now()));
  }

  private CalibrationProviderInvocation invocation() {
    return new CalibrationProviderInvocation(
        "test-model", "test-prompt", null, Duration.ofSeconds(5));
  }

  @ParameterizedTest
  @EnumSource(
      value = CourseAiMode.class,
      names = {"NO_AI", "UNKNOWN"})
  void invokeCutsExecutionWhenScopeHasCourseWithoutAi(CourseAiMode mode) {
    when(modes.modeOf(COURSE_ID)).thenReturn(mode);
    var adapter = new CalibrationProviderAdapter(gateway, registry, credentials, guard, true);

    AiCallScope.with(
        new AiCallAttribution(AiCallDomain.PLATFORM, COURSE_ID, null),
        () -> {
          assertThatThrownBy(() -> adapter.invoke(DEPLOYMENT_ID, credential(), invocation()))
              .isInstanceOf(CourseAiDisabledException.class)
              .satisfies(
                  e -> {
                    var ex = (CourseAiDisabledException) e;
                    assertThat(ex.courseCohortId()).isEqualTo(COURSE_ID);
                    assertThat(ex.domain()).isEqualTo(AiCallDomain.PLATFORM);
                    assertThat(ex.getMessage()).isEqualTo("AI disabled for course");
                  });
          return null;
        });

    verifyNoInteractions(gateway);
  }

  @Test
  void invokePassesWhenScopeHasCourseWithAiEnabled() {
    when(modes.modeOf(COURSE_ID)).thenReturn(CourseAiMode.AI_ENABLED);
    var allowedGuard = new CourseAiGuard(modes, id -> CalibrationPermission.ALLOWED);
    var adapter = new CalibrationProviderAdapter(gateway, registry, credentials, allowedGuard, true);

    var reply =
        AiCallScope.with(
            new AiCallAttribution(AiCallDomain.PLATFORM, COURSE_ID, null),
            () -> adapter.invoke(DEPLOYMENT_ID, credential(), invocation()));

    assertThat(reply).isNotNull();
    assertThat(reply.inputTokens()).isEqualTo(5);
    assertThat(reply.outputTokens()).isEqualTo(10);
    verify(gateway, times(1)).invoke(eq(DEPLOYMENT_ID), any(), any());
  }

  @Test
  void invokeContinuesARunWhenCoursesIsUnavailable() {
    var unavailable = new CourseAiGuard(modes, id -> CalibrationPermission.UNAVAILABLE);
    var adapter = new CalibrationProviderAdapter(gateway, registry, credentials, unavailable, true);

    var reply =
        AiCallScope.with(
            new AiCallAttribution(AiCallDomain.PLATFORM, COURSE_ID, null),
            () -> adapter.invoke(DEPLOYMENT_ID, credential(), invocation()));

    assertThat(reply).isNotNull();
    verify(gateway, times(1)).invoke(eq(DEPLOYMENT_ID), any(), any());
  }

  @Test
  void invokeCutsARunWhenTheCohortNoLongerExists() {
    var notFound = new CourseAiGuard(modes, id -> CalibrationPermission.NOT_FOUND);
    var adapter = new CalibrationProviderAdapter(gateway, registry, credentials, notFound, true);

    AiCallScope.with(
        new AiCallAttribution(AiCallDomain.PLATFORM, COURSE_ID, null),
        () -> {
          assertThatThrownBy(() -> adapter.invoke(DEPLOYMENT_ID, credential(), invocation()))
              .isInstanceOf(CourseCohortNotFoundException.class);
          return null;
        });

    verifyNoInteractions(gateway);
  }

  @Test
  void invokePassesWithoutCourseInScopeInstitutionalCalibration() {
    var adapter = new CalibrationProviderAdapter(gateway, registry, credentials, guard, true);

    // Sin curso: calibración institucional
    var reply =
        AiCallScope.with(
            new AiCallAttribution(AiCallDomain.PLATFORM, null, null),
            () -> adapter.invoke(DEPLOYMENT_ID, credential(), invocation()));

    assertThat(reply).isNotNull();
    verify(gateway, times(1)).invoke(eq(DEPLOYMENT_ID), any(), any());
    verifyNoInteractions(modes);
  }

  @ParameterizedTest
  @EnumSource(
      value = CourseAiMode.class,
      names = {"NO_AI", "UNKNOWN"})
  void invokePassesWhenEnforceIsFalse(CourseAiMode mode) {
    when(modes.modeOf(COURSE_ID)).thenReturn(mode);
    var adapter = new CalibrationProviderAdapter(gateway, registry, credentials, guard, false);

    var reply =
        AiCallScope.with(
            new AiCallAttribution(AiCallDomain.PLATFORM, COURSE_ID, null),
            () -> adapter.invoke(DEPLOYMENT_ID, credential(), invocation()));

    assertThat(reply).isNotNull();
    verify(gateway, times(1)).invoke(eq(DEPLOYMENT_ID), any(), any());
  }
}
