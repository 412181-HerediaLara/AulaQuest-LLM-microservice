package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.gateway;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClientResponseException;

import static org.assertj.core.api.Assertions.assertThat;

/** Public diagnosis depends on status and type, never an upstream message. */
class ModerationFailureDiagnosisTest {
  @Test
  void separatesExternalRateLimitsRejectionAndOutage() {
    assertThat(diagnose(429)).isEqualTo("PROVIDER_RATE_LIMITED");
    assertThat(diagnose(503)).isEqualTo("PROVIDER_UNAVAILABLE");
    assertThat(diagnose(401)).isEqualTo("PROVIDER_REJECTED");
    assertThat(ModerationFailureDiagnosis.of(new IllegalStateException("sentinel-secret")))
        .isEqualTo("INVALID_MODEL_RESPONSE");
    assertThat(ModerationFailureDiagnosis.of(new RuntimeException("429 secret")))
        .isEqualTo("TECHNICAL_FAILURE");
  }

  private static String diagnose(int status) {
    var cause = new RestClientResponseException("sentinel secret", status, "secret", null,
        "provider body".getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);
    return ModerationFailureDiagnosis.of(new RuntimeException(cause));
  }
}
