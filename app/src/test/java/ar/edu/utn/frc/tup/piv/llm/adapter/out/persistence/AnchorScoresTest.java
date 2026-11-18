package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;

class AnchorScoresTest {
  private static final ObjectMapper JSON = new ObjectMapper();

  @Test
  void readsTheReferenceScoreOfEachLevelInAscendingOrder() {
    String anchors = "{\"high\":{\"referenceScore\":90},\"low\":{\"referenceScore\":25},"
        + "\"medium\":{\"referenceScore\":60}}";

    assertThat(AnchorScores.of(JSON, anchors)).containsExactly(25, 60, 90);
  }

  @Test
  void acceptsPlainNumbersAndSkipsLevelsWithoutAScore() {
    assertThat(AnchorScores.of(JSON, "{\"low\":20,\"medium\":{\"behavior\":\"x\"},\"high\":80}"))
        .containsExactly(20, 80);
  }

  @Test
  void dimensionsWithoutAnchorsOrWithInvalidJsonHaveNoScores() {
    assertThat(AnchorScores.of(JSON, "{}")).isEqualTo(List.of());
    assertThat(AnchorScores.of(JSON, "no es json")).isEmpty();
    assertThat(AnchorScores.of(JSON, "null")).isEmpty();
  }
}
