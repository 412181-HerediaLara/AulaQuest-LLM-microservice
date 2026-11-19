package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

import static ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringFixtures.dimension;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Pedido y casos del golden set asistido: lo que entra se valida y lo que
 * devuelve la IA se rechaza si no cumple, nunca se repara. */
class GoldenSetProposalDomainTest {
  private static final List<RubricDimensionSpec> RUBRIC = List.of(dimension("autonomia", 60), dimension("claridad", 40));
  private static final List<ProposedGoldenCase.Turn> TURNS =
      List.of(new ProposedGoldenCase.Turn("STUDENT", "hola"), new ProposedGoldenCase.Turn("TUTOR", "¿qué probaste?"));

  @Test
  void aValidRequestKeepsTheRubricKeys() {
    var input = new GoldenSetProposalInput(null, "Sumá una lista", "ch-1", RUBRIC, 3);

    assertThat(input.keys()).containsExactly("autonomia", "claridad");
  }

  @Test
  void theRequestNeedsAStatementAValidRubricAndOneToFiveCases() {
    assertThatThrownBy(() -> new GoldenSetProposalInput(null, " ", null, RUBRIC, 1)).hasMessageContaining("statement");
    assertThatThrownBy(() -> new GoldenSetProposalInput(null, "e", null, RUBRIC, 0)).hasMessageContaining("count");
    assertThatThrownBy(() -> new GoldenSetProposalInput(null, "e", null, RUBRIC, 13)).hasMessageContaining("count");
    assertThatThrownBy(() -> new GoldenSetProposalInput(null, "e", null, List.of(dimension("a", 50)), 1))
        .hasMessageContaining("total 100");
    assertThatThrownBy(() -> new GoldenSetProposalInput(null, "e", "x".repeat(121), RUBRIC, 1))
        .hasMessageContaining("external_challenge_id");
    assertThatThrownBy(() -> new GoldenSetProposalInput("x".repeat(4001), "e", null, RUBRIC, 1))
        .hasMessageContaining("teacher_prompt");
  }

  @Test
  void aProposedCaseMustScoreAndJustifyExactlyTheRubricKeys() {
    var proposed = new ProposedGoldenCase("LOW", TURNS, Map.of("autonomia", 20, "claridad", 30),
        Map.of("autonomia", "pide la solución", "claridad", "confuso"));

    assertThat(proposed.requireKeys(List.of("autonomia", "claridad"))).isSameAs(proposed);
    assertThatThrownBy(() -> proposed.requireKeys(List.of("autonomia")))
        .isInstanceOf(InvalidAuthoringOutputException.class);
    var missingReason = new ProposedGoldenCase("LOW", TURNS, Map.of("autonomia", 20), Map.of());
    assertThatThrownBy(() -> missingReason.requireKeys(List.of("autonomia")))
        .isInstanceOf(InvalidAuthoringOutputException.class);
  }

  @Test
  void aProposedCaseWithABrokenShapeIsRejected() {
    Map<String, Integer> nullScore = new HashMap<>();
    nullScore.put("a", null);
    var oneTurn = List.of(TURNS.get(0));
    var twoStudents = List.of(TURNS.get(0), TURNS.get(0));
    for (Runnable bad : List.<Runnable>of(
        () -> new ProposedGoldenCase("LOW", null, Map.of(), Map.of()),
        () -> new ProposedGoldenCase("LOW", oneTurn, Map.of(), Map.of()),
        () -> new ProposedGoldenCase("LOW", java.util.Collections.nCopies(13, TURNS.get(0)), Map.of(), Map.of()),
        () -> new ProposedGoldenCase("LOW", twoStudents, Map.of(), Map.of()),
        () -> new ProposedGoldenCase("LOW", TURNS, Map.of("a", 101), Map.of()),
        () -> new ProposedGoldenCase("LOW", TURNS, Map.of("a", -1), Map.of()),
        () -> new ProposedGoldenCase("LOW", TURNS, nullScore, Map.of()),
        () -> new ProposedGoldenCase("LOW", TURNS, Map.of(), Map.of("a", " ")),
        () -> new ProposedGoldenCase("LOW", TURNS, Map.of(), Map.of("a", "x".repeat(2001))),
        () -> new ProposedGoldenCase.Turn("SYSTEM", "x"),
        () -> new ProposedGoldenCase.Turn("TUTOR", ""),
        () -> new ProposedGoldenCase.Turn("TUTOR", null),
        () -> new ProposedGoldenCase.Generation(0, false))) {
      assertThatThrownBy(bad::run).isInstanceOf(InvalidAuthoringOutputException.class);
    }
    assertThat(new ProposedGoldenCase("HIGH", TURNS, null, null).referenceScores()).isEmpty();
  }

  @Test
  void theResultKeepsItsCasesImmutable() {
    var result = new GoldenSetProposalResult("e", null, new java.util.ArrayList<>(),
        new GoldenSetProposalResult.Provenance("v", "m"));

    assertThatThrownBy(() -> result.cases().add(null)).isInstanceOf(UnsupportedOperationException.class);
  }
}
