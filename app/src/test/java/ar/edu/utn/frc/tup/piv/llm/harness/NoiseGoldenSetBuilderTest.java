package ar.edu.utn.frc.tup.piv.llm.harness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class NoiseGoldenSetBuilderTest {

  private static final ObjectMapper JSON = new ObjectMapper();

  private static ObjectNode bundle() throws Exception {
    return (ObjectNode) JSON.readTree("""
        {
          "schema_version": 2,
          "kind": "COURSE",
          "dimensions": [{"key": "a"}, {"key": "b"}],
          "golden_cases": [
            {"reference_scores": {"a": 0, "b": 0}, "score_source": {"a": "TEACHER", "b": "TEACHER"}},
            {"reference_scores": {"a": 0, "b": 0}, "score_source": {"a": "TEACHER", "b": "TEACHER"}}
          ]
        }
        """);
  }

  @Test
  void referencesAreTheMedianOfPriorRunsAndAreMarkedModelAccepted() throws Exception {
    ObjectNode original = bundle();

    ObjectNode built = NoiseGoldenSetBuilder.build(original, List.of(
        List.of(Map.of("a", 10, "b", 20), Map.of("a", 12, "b", 21), Map.of("a", 11, "b", 30)),
        List.of(Map.of("a", 5, "b", 6), Map.of("a", 6, "b", 6))));

    var first = built.get("golden_cases").get(0);
    assertEquals(11, first.get("reference_scores").get("a").asInt());
    assertEquals(21, first.get("reference_scores").get("b").asInt());
    assertEquals("MODEL_ACCEPTED", first.get("score_source").get("a").asText());
    var second = built.get("golden_cases").get(1);
    assertEquals(6, second.get("reference_scores").get("a").asInt());
    assertEquals(6, second.get("reference_scores").get("b").asInt());
  }

  @Test
  void originalBundleIsNotModified() throws Exception {
    ObjectNode original = bundle();

    NoiseGoldenSetBuilder.build(original, List.of(
        List.of(Map.of("a", 1, "b", 1)), List.of(Map.of("a", 2, "b", 2))));

    assertEquals("TEACHER", original.get("golden_cases").get(0).get("score_source").get("a").asText());
  }

  @Test
  void rejectsCaseWithoutPriorRuns() throws Exception {
    assertThrows(IllegalArgumentException.class, () -> NoiseGoldenSetBuilder.build(bundle(),
        List.of(List.of(Map.of("a", 1, "b", 1)), List.of())));
  }

  @Test
  void rejectsMismatchedNumberOfCases() throws Exception {
    assertThrows(IllegalArgumentException.class, () -> NoiseGoldenSetBuilder.build(bundle(),
        List.of(List.of(Map.of("a", 1, "b", 1)))));
  }
}
