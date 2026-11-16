package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringFixtures.dimension;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorAuthoringModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.ProposedCaseScorer;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenSetProposalInput;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenSetProposalResult;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidAuthoringOutputException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ProposedGoldenCase;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.TargetScorePlan;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Golden set asistido: el vector objetivo es la referencia; el evaluador solo pone el ensayo. */
class GoldenSetProposalTaskTest {
  private static final long SEED = 42L;
  private static final List<String> KEYS = List.of("autonomia", "claridad");
  private static final String GOOD = "{\"transcript\":[{\"role\":\"STUDENT\",\"content\":\"no sé\"},"
      + "{\"role\":\"TUTOR\",\"content\":\"¿qué probaste?\"}],"
      + "\"score_justifications\":{\"autonomia\":\"pide todo\",\"claridad\":\"confuso\"}}";
  private static final Map<String, Integer> REHEARSAL = Map.of("autonomia", 20, "claridad", 35);

  private final ObjectMapper mapper = new ObjectMapper();
  private final EvaluatorAuthoringModelPort model = mock(EvaluatorAuthoringModelPort.class);
  private final ProposedCaseScorer scorer = mock(ProposedCaseScorer.class);
  private final GoldenSetProposalTask task = new GoldenSetProposalTask(model, scorer, mapper);

  private String input(int count) throws Exception {
    return mapper.writeValueAsString(new GoldenSetProposalInput("Mirá la autonomía", "Sumá una lista", "ch-1",
        List.of(dimension("autonomia", 60), dimension("claridad", 40)), count));
  }

  private void reply(String text) {
    when(model.ask(anyString(), anyString())).thenReturn(new ModelInvocationResult(text, "fake", "fake-model"));
    when(scorer.score(anyList(), anyString(), anyList(), anyString())).thenReturn(REHEARSAL);
  }

  @Test
  void theReferenceIsTheTargetVectorAndTheRehearsalIsKeptApart() throws Exception {
    reply(GOOD);
    List<Map<String, Integer>> targets = TargetScorePlan.plan(KEYS, 4, SEED);

    var result = mapper.readValue(task.run(input(4), SEED), GoldenSetProposalResult.class);

    assertThat(task.kind()).isEqualTo(AuthoringJobKind.GOLDEN_SET_PROPOSAL);
    assertThat(result.cases()).hasSize(4);
    for (int i = 0; i < 4; i++) {
      var proposed = result.cases().get(i);
      assertThat(proposed.referenceScores()).isEqualTo(targets.get(i));
      assertThat(proposed.referenceSource()).isEqualTo(ProposedGoldenCase.TARGET_SOURCE);
      assertThat(proposed.targetLevel()).isEqualTo(TargetScorePlan.levelOf(targets.get(i)));
      assertThat(proposed.rehearsalScores()).isEqualTo(REHEARSAL);
      assertThat(proposed.scoreJustifications()).containsEntry("autonomia", "pide todo");
    }
    assertThat(result.challengeStatement()).isEqualTo("Sumá una lista");
    assertThat(result.externalChallengeId()).isEqualTo("ch-1");
    assertThat(result.provenance()).isEqualTo(
        new GoldenSetProposalResult.Provenance(GoldenSetProposalTask.GENERATOR_VERSION, "fake-model"));
    assertThat(GoldenSetProposalTask.GENERATOR_VERSION).isEqualTo("golden-case-v4");
  }

  @Test
  void eachCaseAsksForItsOwnTargetAndTheV4Template() throws Exception {
    reply(GOOD);
    List<Map<String, Integer>> targets = TargetScorePlan.plan(KEYS, 3, SEED);

    task.run(input(3), SEED);

    var user = ArgumentCaptor.forClass(String.class);
    verify(model, times(3)).ask(contains("TAREA: CASO_GOLDEN_SET_V4"), user.capture());
    verify(model, times(3)).ask(contains("cada evidencia en español"), anyString());
    verify(model, times(3)).ask(contains("Dejá sin traducir los roles STUDENT y TUTOR, las claves del JSON"),
        anyString());
    assertThat(user.getAllValues().get(1)).contains("<enunciado>\nSumá una lista").contains("CLAVES: autonomia,claridad")
        .contains("OBJETIVO: " + mapper.writeValueAsString(targets.get(1)));
    assertThat(user.getAllValues().get(1)).doesNotContain("NIVEL:");
    verify(scorer, times(3)).score(anyList(), eq("Sumá una lista"), anyList(), eq("Mirá la autonomía"));
  }

  @Test
  void theScoresTheModelReturnsAreIgnoredAsReference() throws Exception {
    reply(GOOD.replace("\"score_justifications\"", "\"reference_scores\":{\"autonomia\":99,\"claridad\":99},"
        + "\"score_justifications\""));
    List<Map<String, Integer>> targets = TargetScorePlan.plan(KEYS, 1, SEED);

    var result = mapper.readValue(task.run(input(1), SEED), GoldenSetProposalResult.class);

    assertThat(result.cases().get(0).referenceScores()).isEqualTo(targets.get(0)).doesNotContainValue(99);
    assertThat(result.cases().get(0).rehearsalScores()).isEqualTo(REHEARSAL);
  }

  @Test
  void aRehearsalThatIsEmptyNeverReplacesTheReference() throws Exception {
    reply(GOOD);
    when(scorer.score(anyList(), anyString(), anyList(), anyString())).thenReturn(Map.of());
    List<Map<String, Integer>> targets = TargetScorePlan.plan(KEYS, 2, SEED);

    var result = mapper.readValue(task.run(input(2), SEED), GoldenSetProposalResult.class);

    for (int i = 0; i < 2; i++) {
      assertThat(result.cases().get(i).referenceScores()).isEqualTo(targets.get(i));
      assertThat(result.cases().get(i).rehearsalScores()).isEmpty();
      assertThat(result.cases().get(i).referenceSource()).isEqualTo(ProposedGoldenCase.TARGET_SOURCE);
    }
  }

  @Test
  void anEvaluatorThatDoesNotCoverTheRubricKeysRejectsTheCase() throws Exception {
    reply(GOOD);
    when(scorer.score(anyList(), anyString(), anyList(), anyString())).thenReturn(Map.of("autonomia", 20));

    assertThatThrownBy(() -> task.run(input(1), SEED)).isInstanceOf(InvalidAuthoringOutputException.class);
  }

  @Test
  void aCaseThatBreaksTheShapeIsRejected() throws Exception {
    String input = input(1);
    for (String bad : List.of("{\"transcript\":\"x\"}", "{\"transcript\":[1]}",
        GOOD.replace(",\"claridad\":\"confuso\"", ""),
        GOOD.replace("\"claridad\":\"confuso\"", "\"claridad\":3"),
        GOOD.replace("\"score_justifications\":{", "\"score_justifications\":[{").replace("confuso\"}", "confuso\"}]"),
        "{\"transcript\":[{\"role\":\"STUDENT\",\"content\":\"a\"},{\"role\":\"TUTOR\",\"content\":\"b\"}]}")) {
      reply(bad);
      assertThatThrownBy(() -> task.run(input, SEED)).as(bad).isInstanceOf(InvalidAuthoringOutputException.class);
    }
  }

  @Test
  void theDefaultRunUsesARandomSeedAndStillProposesTheRequestedCount() throws Exception {
    reply(GOOD);

    var result = mapper.readValue(task.run(input(3)), GoldenSetProposalResult.class);

    assertThat(result.cases()).hasSize(3);
    assertThat(result.cases()).allSatisfy(c -> assertThat(c.referenceSource())
        .isEqualTo(ProposedGoldenCase.TARGET_SOURCE));
  }
}
