package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ApportionmentTest {

  private static Map<String, Long> weights(Object... pairs) {
    Map<String, Long> map = new LinkedHashMap<>();
    for (int i = 0; i < pairs.length; i += 2) {
      map.put((String) pairs[i], ((Number) pairs[i + 1]).longValue());
    }
    return map;
  }

  @Test
  void splitsFifteenByFortyTwentyTwentyTwentyIntoSixThreeThreeThree() {
    var result = Apportionment.largestRemainder(15, weights("mc", 40, "tf", 20, "sw", 20, "es", 20));

    assertThat(result.values()).containsExactly(6, 3, 3, 3);
  }

  @Test
  void givesTheLeftoverToTheFirstKeyOnATie() {
    var result = Apportionment.largestRemainder(10, weights("a", 1, "b", 1, "c", 1));

    assertThat(result.values()).containsExactly(4, 3, 3);
  }

  @Test
  void givesTheLeftoverToTheLargestRemainder() {
    var result = Apportionment.largestRemainder(10, weights("a", 5, "b", 35, "c", 60));

    // 0,5 -> 0 con resto 50; 3,5 -> 3 con resto 50; 6 -> 6: sobra 1 y va a la primera de las empatadas
    assertThat(result.values()).containsExactly(1, 3, 6);
  }

  @Test
  void allZeroWeightsGiveAllZeros() {
    var result = Apportionment.largestRemainder(5, weights("a", 0, "b", 0));

    assertThat(result.values()).containsExactly(0, 0);
  }

  @Test
  void cappedKeyOverflowGoesToTheOthers() {
    var result =
        Apportionment.largestRemainderCapped(
            10, weights("a", 900, "b", 100), Map.of("a", 3, "b", 20));

    assertThat(result).containsEntry("a", 3).containsEntry("b", 7);
  }

  @Test
  void whenCapsAreNotEnoughTheResultIsTheCaps() {
    var result =
        Apportionment.largestRemainderCapped(10, weights("a", 1, "b", 1), Map.of("a", 2, "b", 3));

    assertThat(result).containsEntry("a", 2).containsEntry("b", 3);
  }

  @Test
  void keysWithoutWeightOrCapReceiveNothing() {
    var result =
        Apportionment.largestRemainderCapped(
            3, weights("a", 0, "b", 5, "c", 5), Map.of("a", 5, "b", 5, "c", 0));

    assertThat(result).containsEntry("a", 0).containsEntry("b", 3).containsEntry("c", 0);
  }

  @Test
  void interleavesEqualGroupsAlternately() {
    assertThat(Apportionment.interleave(2, 2)).containsExactly(0, 1, 0, 1);
  }

  @Test
  void interleavesUnevenGroupsByRelativePosition() {
    assertThat(Apportionment.interleave(3, 1)).containsExactly(0, 0, 1, 0);
  }

  @Test
  void interleaveSkipsEmptyGroupsAndHandlesNoGroups() {
    assertThat(Apportionment.interleave(0, 3)).containsExactly(1, 1, 1);
    assertThat(Apportionment.interleave()).isEmpty();
  }

  @Test
  void interleaveKeepsEveryGroupSize() {
    var sequence = Apportionment.interleave(5, 3, 2);

    assertThat(Arrays.stream(sequence).filter(group -> group == 0).count()).isEqualTo(5);
    assertThat(Arrays.stream(sequence).filter(group -> group == 1).count()).isEqualTo(3);
    assertThat(Arrays.stream(sequence).filter(group -> group == 2).count()).isEqualTo(2);
  }
}
