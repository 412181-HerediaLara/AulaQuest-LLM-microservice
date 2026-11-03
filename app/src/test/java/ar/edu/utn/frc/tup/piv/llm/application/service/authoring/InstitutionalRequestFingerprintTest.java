package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

class InstitutionalRequestFingerprintTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  private static String of(String json) throws Exception {
    return InstitutionalRequestFingerprint.of("bundle", "MANUAL", null, MAPPER.readTree(json));
  }

  @Test
  void theOrderOfTheObjectKeysDoesNotChangeTheFingerprint() throws Exception {
    assertThat(of("{\"a\":1,\"b\":{\"x\":[1,2],\"y\":\"z\"}}"))
        .isEqualTo(of("{\"b\":{\"y\":\"z\",\"x\":[1,2]},\"a\":1}"))
        .hasSize(64);
  }

  @Test
  void anyChangeInTheContentTheArrayOrderOrTheKindChangesIt() throws Exception {
    String base = of("{\"a\":[1,2]}");
    assertThat(of("{\"a\":[2,1]}")).isNotEqualTo(base);
    assertThat(of("{\"a\":[1,2,3]}")).isNotEqualTo(base);
    assertThat(of("{\"a\":[]}")).isNotEqualTo(base);
    assertThat(of("{\"a\":\"1\"}")).isNotEqualTo(of("{\"a\":1}"));
    assertThat(InstitutionalRequestFingerprint.of("cases", "MANUAL", null, MAPPER.readTree("{\"a\":[1,2]}")))
        .isNotEqualTo(base);
  }

  @Test
  void nullPartsAreEmptyAndStayInTheirPosition() {
    assertThat(InstitutionalRequestFingerprint.of("k", null, "x")).isNotEqualTo(
        InstitutionalRequestFingerprint.of("k", "x", null));
  }
}
