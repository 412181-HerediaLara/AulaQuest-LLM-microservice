package ar.edu.utn.frc.tup.piv.llm.application.service;

import static ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringFixtures.dimension;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidAuthoringOutputException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ProposedGoldenCase.Turn;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** La nota sugerida sale del evaluador, con el contrato de la calibración. */
class ProposedCaseScorerTest {
  private static final List<Turn> TRANSCRIPT =
      List.of(new Turn("STUDENT", "no sé"), new Turn("TUTOR", "¿qué probaste?"));

  private final ModelInvocationService models = mock(ModelInvocationService.class);
  private final ProposedCaseScorer scorer = new ProposedCaseScorer(models, new ObjectMapper());

  private void answer(String scores, boolean echoHash) {
    doAnswer(call -> {
      var options = (ModelInvocationService.EvaluatorInvocationOptions) call.getArgument(4);
      String hash = echoHash ? options.expectedProfileHash() : "otro";
      return new ModelInvocationResult("{\"schemaVersion\":\"1.0\",\"profileHash\":\"" + hash
          + "\",\"scores\":" + scores + "}", "fake", "fake-model");
    }).when(models).invokeEvaluator(any(), any(), any(), any(), any());
  }

  @Test
  void scoresEachDimensionThroughTheEvaluatorWithTheCalibrationContract() {
    answer("[{\"unitId\":\"autonomia\",\"score\":20},{\"unitId\":\"claridad\",\"score\":35}]", true);

    var scores = scorer.score(List.of(dimension("autonomia", 60), dimension("claridad", 40)), "Sumá una lista", TRANSCRIPT, "Priorizar autonomía");

    assertThat(scores).isEqualTo(Map.of("autonomia", 20, "claridad", 35));
    var system = ArgumentCaptor.forClass(String.class);
    var user = ArgumentCaptor.forClass(String.class);
    var options = ArgumentCaptor.forClass(ModelInvocationService.EvaluatorInvocationOptions.class);
    verify(models).invokeEvaluator(eq(ModelFunction.EVALUATOR), system.capture(), user.capture(), any(), options.capture());
    assertThat(system.getValue()).contains("autonomia (Nombre autonomia, peso 60): Qué evalúa autonomia Anclas: ")
        .contains("claridad (Nombre claridad, peso 40)").contains("\"profileHash\":\"" + options.getValue().expectedProfileHash());
    assertThat(system.getValue()).contains("\nINSTRUCCIONES DOCENTE:\nPriorizar autonomía\n");
    assertThat(user.getValue()).contains("Sumá una lista").contains("no sé").contains("¿qué probaste?");
    assertThat(options.getValue().expectedScoreKeys()).containsExactly("autonomia", "claridad");
    assertThat(options.getValue().requireExplanation()).isFalse();
  }

  @Test
  void aResponseThatDoesNotFollowTheContractIsInvalidOutput() {
    var rubric = List.of(dimension("autonomia", 60), dimension("claridad", 40));

    answer("[{\"unitId\":\"autonomia\",\"score\":20}]", true);
    assertThatThrownBy(() -> scorer.score(rubric, "x", TRANSCRIPT, "Priorizar autonomía")).isInstanceOf(InvalidAuthoringOutputException.class);

    answer("[{\"unitId\":\"autonomia\",\"score\":20},{\"unitId\":\"claridad\",\"score\":35}]", false);
    assertThatThrownBy(() -> scorer.score(rubric, "x", TRANSCRIPT, "Priorizar autonomía")).isInstanceOf(InvalidAuthoringOutputException.class);

    answer("[{\"unitId\":\"autonomia\",\"score\":120},{\"unitId\":\"claridad\",\"score\":35}]", true);
    assertThatThrownBy(() -> scorer.score(rubric, "x", TRANSCRIPT, "Priorizar autonomía")).isInstanceOf(InvalidAuthoringOutputException.class);
  }

  @Test
  void anEmptyGatewayResultIsAFailureNotAScore() {
    when(models.invokeEvaluator(any(), any(), any(), any(), any())).thenReturn(null);

    assertThatThrownBy(() -> scorer.score(List.of(dimension("autonomia", 100)), "x", TRANSCRIPT, "Priorizar autonomía"))
        .isInstanceOf(IllegalStateException.class);
  }
}
