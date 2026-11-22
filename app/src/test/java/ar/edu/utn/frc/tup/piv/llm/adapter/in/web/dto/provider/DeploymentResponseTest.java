package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.provider;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class DeploymentResponseTest {
  private static DeploymentResponse with(Map<String, String> capabilities) {
    return new DeploymentResponse(UUID.randomUUID(), UUID.randomUUID(), "fake", "key", "model", "CANDIDATE",
        Instant.parse("2026-11-18T12:00:00Z"), 1, null, capabilities, false, null);
  }

  @Test
  void reportsNoCertifiedLimitsWhenTheSnapshotIsMissingOrUnusable() {
    for (Map<String, String> capabilities : new Map[] {
        null, Map.of(), Map.of("kind", "chat"), Map.of("context_window_tokens", "abc"),
        Map.of("context_window_tokens", "512", "source", "MANUAL")}) {
      var response = with(capabilities);
      assertThat(response.limitsCertified()).isFalse();
      assertThat(response.limitsSource()).isNull();
    }
  }

  @Test
  void reportsTheManualSource() {
    var response = with(Map.of("context_window_tokens", "204800", "source", "MANUAL"));

    assertThat(response.limitsCertified()).isTrue();
    assertThat(response.limitsSource()).isEqualTo("MANUAL");
  }

  @Test
  void aCertifiedSnapshotWithoutManualSourceCountsAsProvider() {
    assertThat(with(Map.of("context_window_tokens", "131072", "source", "PROVIDER")).limitsSource())
        .isEqualTo("PROVIDER");
    var legacy = with(Map.of("context_window_tokens", "131072"));
    assertThat(legacy.limitsCertified()).isTrue();
    assertThat(legacy.limitsSource()).isEqualTo("PROVIDER");
  }
}
