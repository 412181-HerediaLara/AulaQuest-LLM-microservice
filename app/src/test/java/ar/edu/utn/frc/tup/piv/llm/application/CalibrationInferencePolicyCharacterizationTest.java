package ar.edu.utn.frc.tup.piv.llm.application;

import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationRepetitionProperties;
import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationModelCapabilities;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class CalibrationInferencePolicyCharacterizationTest {
  @Test
  void auditViewPreservesStableKeyOrderAndExplicitNullSettings() {
    CalibrationModelCapabilities capabilities =
        new CalibrationModelCapabilities(new CalibrationModelCapabilities.Inference(false, false, false, false), new CalibrationModelCapabilities.Features(false, false, false, false));

    var auditView = new CalibrationInferencePolicy(new CalibrationRepetitionProperties(3)).resolve(capabilities, 19L).auditView();

    assertThat(new ArrayList<>(auditView.keySet()))
        .containsExactly(
            "version",
            "temperature",
            "topP",
            "topK",
            "seed",
            "structuredJson",
            "maxOutputTokens",
            "capabilities",
            "profile");
    assertThat(auditView)
        .containsEntry("version", "v2")
        .containsEntry("temperature", null)
        .containsEntry("topP", null)
        .containsEntry("topK", null)
        .containsEntry("seed", null)
        .containsEntry("structuredJson", false)
        .containsEntry("maxOutputTokens", 8192)
        .containsEntry("capabilities", capabilities);
  }
}
