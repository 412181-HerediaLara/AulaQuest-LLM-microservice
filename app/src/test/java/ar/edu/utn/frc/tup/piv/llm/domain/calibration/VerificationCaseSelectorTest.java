package ar.edu.utn.frc.tup.piv.llm.domain.calibration;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.calibration.VerificationCaseSelector.Candidate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class VerificationCaseSelectorTest {
  /** Anclas 20 / 50 / 80 en las dos dimensiones. */
  private static final List<List<Integer>> ANCHORS = List.of(List.of(20, 50, 80), List.of(20, 50, 80));

  private static Map<String, Integer> score(int value) {
    return Map.of("a", value, "b", value);
  }

  private static Candidate candidate(int value) {
    return new Candidate(UUID.randomUUID(), score(value));
  }

  private static List<Map<String, Integer>> existing(int... values) {
    List<Map<String, Integer>> all = new ArrayList<>();
    for (int value : values) {
      all.add(score(value));
    }
    return all;
  }

  @Test
  void withNothingToAddNothingIsSelected() {
    assertThat(VerificationCaseSelector.select(existing(20, 50, 80), List.of(), ANCHORS)).isEmpty();
  }

  @Test
  void theNewestCandidatesFillTheFreeSlotsUpToTwelve() {
    var newest = new ArrayList<Candidate>();
    for (int i = 0; i < 10; i++) {
      newest.add(candidate(20 + i * 6));
    }

    var chosen = VerificationCaseSelector.select(existing(20, 50, 80, 50, 20), newest, ANCHORS);

    assertThat(chosen).hasSize(7).containsExactlyElementsOf(newest.subList(0, 7));
  }

  @Test
  void aFullGoldenSetLeavesNoRoom() {
    assertThat(VerificationCaseSelector.select(existing(20, 50, 80, 20, 50, 80, 20, 50, 80, 20, 50, 80),
        List.of(candidate(50)), ANCHORS)).isEmpty();
  }

  @Test
  void withMoreThanFiveCasesTheOldestRedundantCandidateIsSwappedForTheMissingLevel() {
    // Cinco medios ya cubiertos; el más reciente es medio y el único alto es el más viejo.
    var medium1 = candidate(50);
    var medium2 = candidate(52);
    var low = candidate(20);
    var high = candidate(80);

    var chosen = VerificationCaseSelector.select(existing(50, 50, 50, 50, 50, 50, 50, 50, 50, 50),
        List.of(medium1, medium2, low, high), ANCHORS);

    // Quedan 2 lugares: bajo y alto entran aunque no sean los más recientes.
    assertThat(chosen).containsExactlyInAnyOrder(low, high);
  }

  @Test
  void ifTheLevelsCannotBeCoveredOnlyWhatKeepsTheSetWithinTheFreeLimitIsAdded() {
    var medium1 = candidate(50);
    var medium2 = candidate(52);

    var chosen = VerificationCaseSelector.select(existing(50, 50, 50), List.of(medium1, medium2), ANCHORS);

    assertThat(chosen).containsExactly(medium1, medium2);
    var more = VerificationCaseSelector.select(existing(50, 50, 50, 50), List.of(medium1, medium2), ANCHORS);
    assertThat(more).containsExactly(medium1);
  }

  @Test
  void aSetThatAlreadyCoversTheThreeLevelsTakesTheNewestAsTheyCome() {
    var chosen = VerificationCaseSelector.select(existing(20, 50, 80, 50, 50, 50),
        List.of(candidate(51), candidate(52)), ANCHORS);

    assertThat(chosen).hasSize(2);
  }

  @Test
  void aRubricWithoutThreeAnchorsDoesNotRequireCoverage() {
    var chosen = VerificationCaseSelector.select(existing(50, 50, 50, 50, 50, 50),
        List.of(candidate(50), candidate(52)), List.of(List.of(20, 80)));

    assertThat(chosen).hasSize(2);
  }

  @Test
  void previouslyResolvedCasesAlreadyInTheSetAreNeverRemovedByASelection() {
    // Los 12 lugares los ocupan casos que ya estaban (incluidos los resueltos antes): no se reemplazan.
    var chosen = VerificationCaseSelector.select(existing(20, 50, 80, 20, 50, 80, 20, 50, 80, 20, 50, 80),
        List.of(candidate(50)), ANCHORS);

    assertThat(chosen).isEmpty();
  }
}
