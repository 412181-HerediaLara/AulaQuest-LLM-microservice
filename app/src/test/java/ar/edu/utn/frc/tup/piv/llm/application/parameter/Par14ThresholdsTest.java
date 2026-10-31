package ar.edu.utn.frc.tup.piv.llm.application.parameter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Thresholds;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class Par14ThresholdsTest {
  private final ObjectMapper mapper = new ObjectMapper();
  private final Par14Thresholds par14 = new Par14Thresholds();

  private JsonNode json(String text) throws Exception {
    return mapper.readTree(text);
  }

  @Test
  void withoutAnEffectiveValueCalibrationFailsWithServiceUnavailable() {
    assertThatThrownBy(par14::forPlatformRun)
        .isInstanceOf(CodedException.class)
        .satisfies(error -> assertThat(((CodedException) error).code()).isEqualTo("SERVICE_UNAVAILABLE"));
    assertThatThrownBy(() -> par14.forRun(null))
        .isInstanceOf(CodedException.class)
        .satisfies(error -> assertThat(((CodedException) error).code()).isEqualTo("SERVICE_UNAVAILABLE"));
  }

  @Test
  void aPublishedObjectReplacesTheDefaults() throws Exception {
    assertThat(par14.update(null, json("{\"average\":3.5,\"dimension\":8}"), 2)).isTrue();

    assertThat(par14.forPlatformRun()).isEqualTo(new Thresholds(new BigDecimal("3.5"), 8));
  }

  @Test
  void theValueMayArriveAsJsonText() throws Exception {
    assertThat(par14.update(null, json("\"{\\\"average\\\":4,\\\"dimension\\\":9}\""), 1)).isTrue();

    assertThat(par14.forPlatformRun().dimension()).isEqualTo(9);
  }

  @Test
  void anOlderOrEqualVersionDoesNotReplace() throws Exception {
    par14.update(null, json("{\"average\":3,\"dimension\":8}"), 5);

    assertThat(par14.update(null, json("{\"average\":9,\"dimension\":9}"), 5)).isFalse();
    assertThat(par14.update(null, json("{\"average\":9,\"dimension\":9}"), 4)).isFalse();
    assertThat(par14.forPlatformRun().dimension()).isEqualTo(8);
  }

  @Test
  void invalidEventsAreIgnoredAndDoNotCreateAThresholdFallback() throws Exception {
    for (String invalid : new String[] {
        "{\"promedio\":5,\"dimension\":10}", "{\"average\":5}", "{\"average\":\"5\",\"dimension\":10}",
        "{\"average\":-1,\"dimension\":10}", "{\"average\":5,\"dimension\":101}",
        "{\"average\":5,\"dimension\":-1}", "{\"average\":5,\"dimension\":1.5}", "{\"average\":500,\"dimension\":10}",
        "{\"average\":100.9,\"dimension\":10}", "{\"average\":5,\"dimension\":\"10\"}",
        "\"not json\"", "null"}) {
      assertThat(par14.update(null, json(invalid), 1)).as(invalid).isFalse();
    }
    assertThat(par14.update(null, null, 1)).isFalse();
    assertThatThrownBy(par14::forPlatformRun)
        .isInstanceOf(CodedException.class)
        .satisfies(error -> assertThat(((CodedException) error).code()).isEqualTo("SERVICE_UNAVAILABLE"));
  }

  @Test
  void theCeilingItselfIsAccepted() throws Exception {
    assertThat(par14.update(null, json("{\"average\":100,\"dimension\":100}"), 1)).isTrue();

    assertThat(par14.forPlatformRun()).isEqualTo(new Thresholds(new BigDecimal("100"), 100));
  }
}
