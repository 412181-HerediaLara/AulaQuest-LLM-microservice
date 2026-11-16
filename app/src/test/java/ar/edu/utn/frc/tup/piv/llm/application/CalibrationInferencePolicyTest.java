package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationModelCapabilities;
import org.junit.jupiter.api.Test;

class CalibrationInferencePolicyTest {
  @Test
  void resolvesCapabilityDrivenSettingsWithoutProviderNames() {
    var policy = new CalibrationInferencePolicy(2048);
    var caps = new CalibrationModelCapabilities(new CalibrationModelCapabilities.Inference(true, true, true, true), new CalibrationModelCapabilities.Features(true, true, true, true));
    var resolved = policy.resolve(caps, 42L);
    assertThat(resolved.settings().policyVersion()).isEqualTo("v2");
    assertThat(resolved.settings().temperature()).isZero();
    assertThat(resolved.settings().topP()).isEqualTo(1d);
    assertThat(resolved.settings().topK()).isNull();
    assertThat(resolved.settings().seed()).isEqualTo(42L);
    assertThat(resolved.settings().structuredJson()).isTrue();
    assertThat(resolved.settings().maxOutputTokens()).isEqualTo(2048);
  }

  @Test
  void requestsStructuredJsonOnlyWhenTheModelSupportsIt() {
    var policy = new CalibrationInferencePolicy(2048);
    var supported = new CalibrationModelCapabilities(new CalibrationModelCapabilities.Inference(false, false, false, false),
        new CalibrationModelCapabilities.Features(false, false, true, false));
    var unsupported = new CalibrationModelCapabilities(new CalibrationModelCapabilities.Inference(false, false, false, false),
        new CalibrationModelCapabilities.Features(false, false, false, false));

    assertThat(policy.resolve(supported, 1L).settings().structuredJson()).isTrue();
    assertThat(policy.resolve(supported, 1L).auditView()).containsEntry("structuredJson", true);
    assertThat(policy.resolve(unsupported, 1L).settings().structuredJson()).isFalse();
    assertThat(policy.resolve(unsupported, 1L).auditView()).containsEntry("structuredJson", false);
  }

  @Test
  void leavesUnsupportedCapabilitiesAsNull() {
    var policy = new CalibrationInferencePolicy(2048);
    var caps = new CalibrationModelCapabilities(new CalibrationModelCapabilities.Inference(false, false, false, false), new CalibrationModelCapabilities.Features(false, false, false, false));
    var resolved = policy.resolve(caps, 7L);
    assertThat(resolved.settings().structuredJson()).isFalse();
    assertThat(resolved.settings().temperature()).isNull();
    assertThat(resolved.settings().topP()).isNull();
    assertThat(resolved.settings().seed()).isNull();
    assertThat(resolved.capabilities()).isSameAs(caps);
  }

  @Test
  void auditViewIsAnImmutableSnapshot() {
    var policy = new CalibrationInferencePolicy(2048);
    var caps = new CalibrationModelCapabilities(new CalibrationModelCapabilities.Inference(true, true, false, true), new CalibrationModelCapabilities.Features(false, true, false, false));
    var view = policy.resolve(caps, 3L).auditView();
    assertThat(view)
        .containsKeys(
            "version",
            "temperature",
            "topP",
            "topK",
            "seed",
            "structuredJson",
            "maxOutputTokens",
            "capabilities");
    assertThat(view.get("capabilities")).isSameAs(caps);
    assertThatThrownBy(() -> view.put("extra", 1))
        .isInstanceOf(UnsupportedOperationException.class);
  }
}
