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
  private static final Map<String, List<Integer>> ANCHORS =
      Map.of("a", List.of(20, 50, 80), "b", List.of(20, 50, 80));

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
        List.of(candidate(50), candidate(52)), Map.of("a", List.of(20, 80)));

    assertThat(chosen).hasSize(2);
  }

  @Test
  void coverageIsMeasuredPerCriterionOnItsOwnScale() {
    // Diez casos guardados sin ningún alto en "a": los dos lugares libres se
    // llenan con candidatos altos en "a" y los candidatos sobrantes salen.
    var existing = List.of(pair(20, 20), pair(20, 50), pair(50, 80), pair(50, 20), pair(20, 50),
        pair(20, 80), pair(50, 20), pair(50, 50), pair(20, 80), pair(20, 20));
    var newest = List.of(pair(20, 20), pair(50, 50)).stream().map(scores -> new Candidate(UUID.randomUUID(), scores))
        .toList();
    var highA1 = new Candidate(UUID.randomUUID(), pair(80, 50));
    var highA2 = new Candidate(UUID.randomUUID(), pair(80, 20));
    var candidates = new ArrayList<>(newest);
    candidates.add(highA1);
    candidates.add(highA2);

    var chosen = VerificationCaseSelector.select(existing, candidates, ANCHORS);

    assertThat(chosen).containsExactlyInAnyOrder(highA1, highA2);
  }

  private static Map<String, Integer> pair(int a, int b) {
    return Map.of("a", a, "b", b);
  }

  @Test
  void previouslyResolvedCasesAlreadyInTheSetAreNeverRemovedByASelection() {
    // Los 12 lugares los ocupan casos que ya estaban (incluidos los resueltos antes): no se reemplazan.
    var chosen = VerificationCaseSelector.select(existing(20, 50, 80, 20, 50, 80, 20, 50, 80, 20, 50, 80),
        List.of(candidate(50)), ANCHORS);

    assertThat(chosen).isEmpty();
  }
}
