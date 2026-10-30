package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringFixtures.dimension;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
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
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Golden set asistido: una llamada por caso, anclas rotadas; las notas las pone el evaluador. */
class GoldenSetProposalTaskTest {
  private static final String GOOD = "{\"transcript\":[{\"role\":\"STUDENT\",\"content\":\"no sé\"},"
      + "{\"role\":\"TUTOR\",\"content\":\"¿qué probaste?\"}],"
      + "\"score_justifications\":{\"autonomia\":\"pide todo\",\"claridad\":\"confuso\"}}";
  private static final Map<String, Integer> SCORES = Map.of("autonomia", 20, "claridad", 35);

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
    when(scorer.score(anyList(), anyString(), anyList(), anyString())).thenReturn(SCORES);
  }

  @Test
  void proposesOneCasePerCallRotatingTheAnchors() throws Exception {
    reply(GOOD);

    var result = mapper.readValue(task.run(input(4)), GoldenSetProposalResult.class);

    assertThat(task.kind()).isEqualTo(AuthoringJobKind.GOLDEN_SET_PROPOSAL);
    assertThat(result.cases()).extracting(c -> c.targetLevel()).containsExactly("LOW", "MEDIUM", "HIGH", "LOW");
    assertThat(result.cases().get(0).referenceScores()).containsEntry("autonomia", 20).containsEntry("claridad", 35);
    assertThat(result.cases().get(0).scoreJustifications()).containsEntry("autonomia", "pide todo");
    assertThat(result.challengeStatement()).isEqualTo("Sumá una lista");
    assertThat(result.externalChallengeId()).isEqualTo("ch-1");
    assertThat(result.provenance()).isEqualTo(
        new GoldenSetProposalResult.Provenance(GoldenSetProposalTask.GENERATOR_VERSION, "fake-model"));
    var user = ArgumentCaptor.forClass(String.class);
    verify(model, times(4)).ask(org.mockito.ArgumentMatchers.contains("TAREA: CASO_GOLDEN_SET_V3"), user.capture());
    verify(model, times(4)).ask(org.mockito.ArgumentMatchers.contains("cada evidencia en español"), anyString());
    verify(model, times(4)).ask(
        org.mockito.ArgumentMatchers.contains("Dejá sin traducir los roles STUDENT y TUTOR, las claves del JSON"), anyString());
    assertThat(user.getAllValues().get(1)).contains("<enunciado>\nSumá una lista").contains("CLAVES: autonomia,claridad")
        .contains("NIVEL: MEDIUM");
    verify(scorer, times(4)).score(anyList(), org.mockito.ArgumentMatchers.eq("Sumá una lista"), anyList(),
        org.mockito.ArgumentMatchers.eq("Mirá la autonomía"));
  }

  @Test
  void theGeneratorScoresAreIgnoredInFavourOfTheEvaluatorOnes() throws Exception {
    reply(GOOD.replace("\"score_justifications\"", "\"reference_scores\":{\"autonomia\":99,\"claridad\":99},"
        + "\"score_justifications\""));

    var result = mapper.readValue(task.run(input(1)), GoldenSetProposalResult.class);

    assertThat(result.cases().get(0).referenceScores()).isEqualTo(SCORES);
  }

  @Test
  void anEvaluatorThatDoesNotCoverTheRubricKeysRejectsTheCase() throws Exception {
    reply(GOOD);
    when(scorer.score(anyList(), anyString(), anyList(), anyString())).thenReturn(Map.of("autonomia", 20));

    assertThatThrownBy(() -> task.run(input(1))).isInstanceOf(InvalidAuthoringOutputException.class);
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
      assertThatThrownBy(() -> task.run(input)).as(bad).isInstanceOf(InvalidAuthoringOutputException.class);
    }
  }
}
