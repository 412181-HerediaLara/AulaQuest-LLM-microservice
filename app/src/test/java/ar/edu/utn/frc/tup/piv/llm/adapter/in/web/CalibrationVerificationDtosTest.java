package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CalibrationVerificationDtosTest {

  @Test
  void updatePolicyRequestEnforcesReasonWhenDisabled() {
    UUID courseId = UUID.randomUUID();

    assertThatThrownBy(() -> new CalibrationVerificationDtos.UpdatePolicyRequest(courseId, false, 3600, null))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("VERIFICATION_DISABLE_REASON_REQUIRED");

    assertThatThrownBy(() -> new CalibrationVerificationDtos.UpdatePolicyRequest(courseId, false, 3600, "   "))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("VERIFICATION_DISABLE_REASON_REQUIRED");

    var enabledReq = new CalibrationVerificationDtos.UpdatePolicyRequest(courseId, true, 3600, null);
    assertThat(enabledReq.enabled()).isTrue();
    assertThat(enabledReq.reason()).isNull();

    var disabledWithReason = new CalibrationVerificationDtos.UpdatePolicyRequest(
        courseId, false, 3600, "  Mantenimiento programado  ");
    assertThat(disabledWithReason.enabled()).isFalse();
    assertThat(disabledWithReason.reason()).isEqualTo("Mantenimiento programado");
  }

  @Test
  void triggerManualVerificationRequestEnforcesReason() {
    assertThatThrownBy(() -> new CalibrationVerificationDtos.TriggerManualVerificationRequest(null))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("MANUAL_VERIFICATION_REASON_REQUIRED");

    assertThatThrownBy(() -> new CalibrationVerificationDtos.TriggerManualVerificationRequest("   "))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("MANUAL_VERIFICATION_REASON_REQUIRED");

    var req = new CalibrationVerificationDtos.TriggerManualVerificationRequest("  Auditoría externa  ");
    assertThat(req.reason()).isEqualTo("Auditoría externa");
  }

  @Test
  void reactivateCalibrationRequestEnforcesReason() {
    assertThatThrownBy(() -> new CalibrationVerificationDtos.ReactivateCalibrationRequest(null))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("MANUAL_VERIFICATION_REASON_REQUIRED");

    assertThatThrownBy(() -> new CalibrationVerificationDtos.ReactivateCalibrationRequest("   "))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("MANUAL_VERIFICATION_REASON_REQUIRED");

    var req = new CalibrationVerificationDtos.ReactivateCalibrationRequest("  Rollback a versión aprobada  ");
    assertThat(req.reason()).isEqualTo("Rollback a versión aprobada");
  }

  @Test
  void policyResponseAndSummaryRecordFields() {
    UUID policyId = UUID.randomUUID();
    UUID courseId = UUID.randomUUID();
    UUID userId = UUID.randomUUID();
    OffsetDateTime now = OffsetDateTime.now();

    var policy = new CalibrationVerificationDtos.PolicyResponse(
        policyId, courseId, true, 86400, now.plusDays(1), now, userId, now);
    assertThat(policy.policyId()).isEqualTo(policyId);
    assertThat(policy.courseCohortId()).isEqualTo(courseId);
    assertThat(policy.enabled()).isTrue();
    assertThat(policy.intervalSeconds()).isEqualTo(86400);

    UUID verificationId = UUID.randomUUID();
    UUID activationId = UUID.randomUUID();
    var summary = new CalibrationVerificationDtos.VerificationSummaryResponse(
        verificationId, courseId, activationId, null, "win-1", "SCHEDULED", null,
        "QUEUED", 0, null, now, null, null, null);
    assertThat(summary.verificationId()).isEqualTo(verificationId);
    assertThat(summary.state()).isEqualTo("QUEUED");

    var detail = new CalibrationVerificationDtos.VerificationDetailResponse(
        verificationId, courseId, activationId, null, "win-1", "SCHEDULED", null,
        "PASSED", 1, null, now, now, now, null,
        "VALID", "AVAILABLE", UUID.randomUUID(), "fingerprint-123",
        "provider", "model", "v1", Map.of("mae", 0.05), "OK", now);
    assertThat(detail.calibrationValidity()).isEqualTo("VALID");
    assertThat(detail.evaluatorAvailability()).isEqualTo("AVAILABLE");
    assertThat(detail.metricSummary()).containsEntry("mae", 0.05);

    var status = new CalibrationVerificationDtos.CalibrationStatusResponse(
        true, "ACTIVE", UUID.randomUUID(), "VALID", "AVAILABLE", UUID.randomUUID(), "OK");
    assertThat(status.registered()).isTrue();
    assertThat(status.calibrationValidity()).isEqualTo("VALID");
  }

  @Test
  void calibrationProblemDetailsConstantsAndMapping() {
    assertThat(CalibrationProblemDetails.code(new RuntimeException("VERIFICATION_NOT_FOUND")))
        .isEqualTo("VERIFICATION_NOT_FOUND");
    assertThat(CalibrationProblemDetails.code(new RuntimeException("HISTORICAL_CALIBRATION_NOT_REACTIVATABLE")))
        .isEqualTo("HISTORICAL_CALIBRATION_NOT_REACTIVATABLE");
    assertThat(CalibrationProblemDetails.code(new RuntimeException("UNKNOWN_ERROR")))
        .isEqualTo("GENERIC_ERROR");

    assertThat(CalibrationProblemDetails.detail(new RuntimeException("det"), "VERIFICATION_NOT_FOUND"))
        .isEqualTo("La operación de calibración no pudo completarse.");
    assertThat(CalibrationProblemDetails.detail(new RuntimeException("det"), "GENERIC_ERROR"))
        .isEqualTo("det");
  }
}
