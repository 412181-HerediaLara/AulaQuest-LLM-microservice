package ar.edu.utn.frc.tup.piv.llm.domain.verification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class VerificationResultTest {

  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID DEPLOYMENT = UUID.randomUUID();
  private static final UUID INCIDENT = UUID.randomUUID();
  private static final String REASON = "QUOTA_EXCEEDED";

  private static VerificationResult result(UUID course, UUID deployment, String reason,
      UUID incident) {
    return new VerificationResult(course, deployment, reason, incident);
  }

  @Test
  void idIsStableForTheSameResult() {
    assertThat(result(COURSE, DEPLOYMENT, REASON, INCIDENT).verificationResultId())
        .isEqualTo(result(COURSE, DEPLOYMENT, REASON, INCIDENT).verificationResultId());
  }

  @Test
  void idChangesWithCourseDeploymentReasonAndIncident() {
    UUID id = result(COURSE, DEPLOYMENT, REASON, INCIDENT).verificationResultId();
    assertThat(result(UUID.randomUUID(), DEPLOYMENT, REASON, INCIDENT).verificationResultId())
        .isNotEqualTo(id);
    assertThat(result(COURSE, UUID.randomUUID(), REASON, INCIDENT).verificationResultId())
        .isNotEqualTo(id);
    assertThat(result(COURSE, DEPLOYMENT, "BACKEND_ERROR", INCIDENT).verificationResultId())
        .isNotEqualTo(id);
    assertThat(result(COURSE, DEPLOYMENT, REASON, UUID.randomUUID()).verificationResultId())
        .isNotEqualTo(id);
  }

  @Test
  void incidentIsOptionalWithoutCollidingWithAnExplicitId() {
    VerificationResult withoutIncident = result(COURSE, DEPLOYMENT, REASON, null);
    assertThat(withoutIncident.incidentId()).isNull();
    assertThat(withoutIncident.verificationResultId())
        .isNotEqualTo(result(COURSE, DEPLOYMENT, REASON, INCIDENT).verificationResultId());
  }

  @Test
  void rejectsMissingRequiredValues() {
    assertThatNullPointerException()
        .isThrownBy(() -> result(null, DEPLOYMENT, REASON, INCIDENT));
    assertThatNullPointerException()
        .isThrownBy(() -> result(COURSE, null, REASON, INCIDENT));
    assertThatNullPointerException()
        .isThrownBy(() -> result(COURSE, DEPLOYMENT, null, INCIDENT));
  }

  @Test
  void rejectsBlankReasonCode() {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> result(COURSE, DEPLOYMENT, "   ", INCIDENT))
        .withMessage("VERIFICATION_REASON_CODE_BLANK");
  }
}
