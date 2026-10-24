package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringFixtures.dimension;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorAuthoringModelPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenSetProposalInput;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenSetProposalResult;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidAuthoringOutputException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Golden set asistido: una llamada por caso, anclas rotadas y notas validadas. */
class GoldenSetProposalTaskTest {
  private static final String GOOD = "{\"transcript\":[{\"role\":\"STUDENT\",\"content\":\"no sé\"},"
      + "{\"role\":\"TUTOR\",\"content\":\"¿qué probaste?\"}],"
      + "\"reference_scores\":{\"autonomia\":20,\"claridad\":35},"
      + "\"score_justifications\":{\"autonomia\":\"pide todo\",\"claridad\":\"confuso\"}}";

  private final ObjectMapper mapper = new ObjectMapper();
  private final EvaluatorAuthoringModelPort model = mock(EvaluatorAuthoringModelPort.class);
  private final GoldenSetProposalTask task = new GoldenSetProposalTask(model, mapper);

  private String input(int count) throws Exception {
    return mapper.writeValueAsString(new GoldenSetProposalInput("Mirá la autonomía", "Sumá una lista", "ch-1",
        List.of(dimension("autonomia", 60), dimension("claridad", 40)), count));
  }

  private void reply(String text) {
    when(model.ask(anyString(), anyString())).thenReturn(new ModelInvocationResult(text, "fake", "fake-model"));
  }

  @Test
  void proposesOneCasePerCallRotatingTheAnchors() throws Exception {
    reply(GOOD);

    var result = mapper.readValue(task.run(input(4)), GoldenSetProposalResult.class);

    assertThat(task.kind()).isEqualTo(AuthoringJobKind.GOLDEN_SET_PROPOSAL);
    assertThat(result.cases()).extracting(c -> c.targetLevel()).containsExactly("LOW", "MEDIUM", "HIGH", "LOW");
    assertThat(result.cases().get(0).referenceScores()).containsEntry("autonomia", 20).containsEntry("claridad", 35);
    assertThat(result.challengeStatement()).isEqualTo("Sumá una lista");
    assertThat(result.externalChallengeId()).isEqualTo("ch-1");
    assertThat(result.provenance()).isEqualTo(
        new GoldenSetProposalResult.Provenance(GoldenSetProposalTask.GENERATOR_VERSION, "fake-model"));
    var user = ArgumentCaptor.forClass(String.class);
    verify(model, times(4)).ask(org.mockito.ArgumentMatchers.contains("TAREA: CASO_GOLDEN_SET_V2"), user.capture());
    verify(model, times(4)).ask(org.mockito.ArgumentMatchers.contains("cada justificación en español"), anyString());
    verify(model, times(4)).ask(
        org.mockito.ArgumentMatchers.contains("Dejá sin traducir los roles STUDENT y TUTOR, las claves del JSON"), anyString());
    assertThat(user.getAllValues().get(1)).contains("<enunciado>\nSumá una lista").contains("CLAVES: autonomia,claridad")
        .contains("NIVEL: MEDIUM");
  }

  @Test
  void aCaseThatBreaksTheShapeIsRejected() throws Exception {
    String input = input(1);
    for (String bad : List.of("{\"transcript\":\"x\"}", "{\"transcript\":[1]}",
        GOOD.replace("\"claridad\":35", "\"claridad\":35.5"),
        GOOD.replace("\"claridad\":35", "\"claridad\":\"35\""),
        GOOD.replace(",\"claridad\":35", ""),
        GOOD.replace("\"claridad\":\"confuso\"", "\"claridad\":3"),
        GOOD.replace("\"reference_scores\":{", "\"reference_scores\":[{").replace("35},", "35}],"),
        "{\"transcript\":[{\"role\":\"STUDENT\",\"content\":\"a\"},{\"role\":\"TUTOR\",\"content\":\"b\"}]}")) {
      reply(bad);
      assertThatThrownBy(() -> task.run(input)).as(bad).isInstanceOf(InvalidAuthoringOutputException.class);
    }
  }
}
