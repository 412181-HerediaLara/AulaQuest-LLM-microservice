package ar.edu.utn.frc.tup.piv.llm.application.parameter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringRule;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

class StagedScoringPropertiesTest {
  private static <T> T bind(Map<String, String> values, String prefix, Class<T> type) {
    return new Binder(new MapConfigurationPropertySource(values)).bindOrCreate(prefix, type);
  }

  @Test
  void bindingTakesTheAdoptedDefaults() {
    var bound = bind(Map.of(), "llm.calibration.staged", StagedScoringProperties.class);

    assertThat(bound).isEqualTo(new StagedScoringProperties(2, 5, 10, 20));
    assertThat(bound.toRule(20)).isEqualTo(StagedScoringRule.defaults());
  }

  @Test
  void bindingReadsTheConfiguredValues() {
    var bound = bind(Map.of("llm.calibration.staged.initial-calls", "3",
        "llm.calibration.staged.max-calls", "4", "llm.calibration.staged.agreement-final", "8",
        "llm.calibration.staged.agreement-dimension", "12"), "llm.calibration.staged",
        StagedScoringProperties.class);

    assertThat(bound.toRule(12)).isEqualTo(new StagedScoringRule(3, 4, 8, 12, 12));
  }

  @Test
  void reasoningEffortDefaultsToNoneWhenBound() {
    var bound = bind(Map.of(), "llm.calibration", CalibrationRepetitionProperties.class);

    assertThat(bound.reasoningEffort()).isEqualTo("none");
    assertThat(bound.repetitions()).isEqualTo(5);
  }

  @Test
  void rangesAreValidated() {
    assertThatThrownBy(() -> new StagedScoringProperties(1, 5, 10, 20)).hasMessageContaining("initial-calls");
    assertThatThrownBy(() -> new StagedScoringProperties(6, 6, 10, 20)).hasMessageContaining("initial-calls");
    assertThatThrownBy(() -> new StagedScoringProperties(2, 6, 10, 20)).hasMessageContaining("max-calls");
    assertThatThrownBy(() -> new StagedScoringProperties(3, 2, 10, 20)).hasMessageContaining("max-calls");
    assertThatThrownBy(() -> new StagedScoringProperties(2, 5, -1, 20)).hasMessageContaining("agreement");
    assertThatThrownBy(() -> new StagedScoringProperties(2, 5, 10, 101)).hasMessageContaining("agreement");
    assertThatThrownBy(() -> new StagedScoringProperties(2, 5, 101, 20)).hasMessageContaining("agreement");
    assertThatThrownBy(() -> new StagedScoringProperties(2, 5, 10, -1)).hasMessageContaining("agreement");
  }
}
