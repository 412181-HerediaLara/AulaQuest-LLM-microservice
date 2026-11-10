package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationHierarchyPort;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.ChallengeOverlay;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Las fallas de negocio de los repositorios de calibración llegan al handler HTTP como
 * {@link CodedException} con el estado histórico (409/422) y sin el wrapper de {@code @Repository}.
 */
class CalibrationRepositoryCodedFailuresTest {
  private static final String CALIBRATION_DETAIL =
      "La operación de verificación de calibración no pudo completarse.";

  private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
  private final CallerIdentity caller = new CallerIdentity("it", UUID.randomUUID(), "req", "trace");

  @Test
  void overlayRevisionConflictIsCodedAs409() {
    var repository = new CalibrationHierarchyRepository(jdbc, new ObjectMapper());
    ChallengeOverlay overlay = overlay();
    doReturn(0).when(jdbc).update(anyString(), any(Object[].class));
    doReturn(true).when(jdbc).queryForObject(anyString(), eq(Boolean.class), any(Object[].class));

    assertThatThrownBy(() -> repository.saveOverlay(overlay, caller))
        .isInstanceOfSatisfying(CodedException.class, e -> {
          assertThat(e.code()).isEqualTo("CALIBRATION_OVERLAY_REVISION_CONFLICT");
          assertThat(LlmErrorCode.statusOf(e).value()).isEqualTo(409);
          assertThat(e.getMessage()).isEqualTo(CALIBRATION_DETAIL);
          assertThat(e.params()).containsEntry("overlayId", overlay.id());
        });
  }

  @Test
  void missingBaselineIsCodedAs409() {
    var repository = new CalibrationHierarchyRepository(jdbc, new ObjectMapper());
    ChallengeOverlay overlay = overlay();
    doReturn(0).when(jdbc).update(anyString(), any(Object[].class));
    doReturn(false).when(jdbc).queryForObject(anyString(), eq(Boolean.class), any(Object[].class));

    assertThatThrownBy(() -> repository.saveOverlay(overlay, caller))
        .isInstanceOfSatisfying(CodedException.class, e -> {
          assertThat(e.code()).isEqualTo("CALIBRATION_BASELINE_NOT_FOUND");
          assertThat(LlmErrorCode.statusOf(e).value()).isEqualTo(409);
          assertThat(e.getMessage()).isEqualTo(CALIBRATION_DETAIL);
          assertThat(e.params()).containsEntry("baselineId", overlay.baselineId());
        });
  }

  @Test
  void missingDelegatedUserIsCodedAs409() {
    var repository = new CalibrationHierarchyRepository(jdbc, new ObjectMapper());
    var withoutUser = new CallerIdentity("it", null, "req", "trace");

    for (CallerIdentity anonymous : new CallerIdentity[] {null, withoutUser}) {
      assertThatThrownBy(() -> repository.saveOverlay(overlay(), anonymous))
          .isInstanceOfSatisfying(CodedException.class, e -> {
            assertThat(e.code()).isEqualTo("CALIBRATION_CALLER_NOT_FOUND");
            assertThat(LlmErrorCode.statusOf(e).value()).isEqualTo(409);
          });
    }
    var port = mock(CalibrationHierarchyPort.class, CALLS_REAL_METHODS);
    assertThatThrownBy(() -> port.saveOverlay(overlay()))
        .isInstanceOfSatisfying(CodedException.class, e -> {
          assertThat(e.code()).isEqualTo("CALIBRATION_CALLER_NOT_FOUND");
          assertThat(LlmErrorCode.statusOf(e).value()).isEqualTo(409);
          assertThat(e.getMessage()).isEqualTo(CALIBRATION_DETAIL);
        });
  }

  @Test
  void ineligibleDraftResourcesAreCodedAs409() {
    var repository = new CalibrationRunRepository(jdbc, new ObjectMapper(), ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
    doReturn(0).when(jdbc).update(anyString(), any(Object[].class));
    UUID course = UUID.randomUUID();

    assertThatThrownBy(() -> repository.createDraftRun(course, UUID.randomUUID(), target(),
        UUID.randomUUID(), UUID.randomUUID()))
        .isInstanceOfSatisfying(CodedException.class, e -> {
          assertThat(e.code()).isEqualTo("CALIBRATION_RESOURCE_NOT_ELIGIBLE");
          assertThat(LlmErrorCode.statusOf(e).value()).isEqualTo(409);
          assertThat(e.getMessage()).isEqualTo(CALIBRATION_DETAIL);
          assertThat(e.params()).containsEntry("courseId", course);
        });
  }

  @Test
  void unpublishedInstitutionalResourcesAreCodedAs409() {
    var repository = new CalibrationRunRepository(jdbc, new ObjectMapper(), ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
    doReturn(0).when(jdbc).update(anyString(), any(Object[].class));
    doReturn(0).when(jdbc).queryForObject(anyString(), eq(Integer.class), any(Object[].class));

    assertThatThrownBy(() -> repository.createPlatform(target(), null, UUID.randomUUID()))
        .isInstanceOfSatisfying(CodedException.class, e -> {
          assertThat(e.code()).isEqualTo("LLM_INSTITUTIONAL_RESOURCES_NOT_PUBLISHED");
          assertThat(LlmErrorCode.statusOf(e).value()).isEqualTo(409);
          assertThat(e.getMessage())
              .isEqualTo("El perfil institucional requiere versiones PLATFORM publicadas");
        });
    assertThatThrownBy(() -> repository.profile(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()))
        .isInstanceOfSatisfying(CodedException.class, e -> {
          assertThat(e.code()).isEqualTo("LLM_INSTITUTIONAL_RESOURCES_NOT_PUBLISHED");
          assertThat(LlmErrorCode.statusOf(e).value()).isEqualTo(409);
          assertThat(e.getMessage())
              .isEqualTo("El perfil requiere Golden Set y rúbrica institucionales publicados");
        });
  }

  @Test
  void profileLinkConsistencyFailureStaysAnInternalStateException() {
    var repository = new CalibrationRunRepository(jdbc, new ObjectMapper(), ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
    doReturn(0).when(jdbc).update(anyString(), any(Object[].class));

    assertThatThrownBy(() -> repository.bindEffectiveProfile(UUID.randomUUID(), UUID.randomUUID()))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("CALIBRATION_RUN_PROFILE_LINK_FAILED");
  }

  private static CalibrationRunRepository.CalibrationTarget target() {
    return new CalibrationRunRepository.CalibrationTarget(
        UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
  }

  private static ChallengeOverlay overlay() {
    return new ChallengeOverlay(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
        UUID.randomUUID(), "REVIEW_REQUIRED", 2, "INHERITED");
  }
}
