package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.service.EffectiveRubricResolver.EffectiveDimension;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluatorPrompt;
import ar.edu.utn.frc.tup.piv.llm.application.service.ExplainedEvaluatorPrompt;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ExplainedEvaluatorPromptTest {
  private final ObjectMapper mapper = new ObjectMapper();

  private static EffectiveDimension dim(String key, String weight) {
    return new EffectiveDimension(
        key, key, "criterio de " + key, null, new BigDecimal(weight), EffectiveDimension.Origin.OVERLAY);
  }

  @Test
  void theExplainedPromptKeepsTheRubricPromptAndAddsTheFormat() {
    var dimensions = List.of(dim("diseño", "60"), dim("tests", "40"));

    var explained = ExplainedEvaluatorPrompt.render(dimensions);

    String rubricPrompt = EvaluatorPrompt.renderEffective(dimensions).systemPrompt();
    assertThat(explained.systemPrompt())
        .startsWith(rubricPrompt)
        .contains("\"justification\"", "\"confidence\"", "280 caracteres", "entre 0 y 1");
    assertThat(explained.keys()).containsExactly("diseño", "tests");
  }

  @Test
  void parsesScoresJustificationsAndRoundsTheConfidenceToTwoDecimals() throws Exception {
    var node = mapper.readTree(
        "{\"diseño\":80,\"tests\":60,\"justification\":{\"diseño\":\" capas claras \",\"tests\":\"pocos casos\"},"
            + "\"confidence\":0.825}");

    var parsed = ExplainedEvaluatorPrompt.parse(node, Set.of("diseño", "tests"));

    assertThat(parsed.scores()).containsEntry("diseño", 80).containsEntry("tests", 60);
    assertThat(parsed.justifications()).containsEntry("diseño", "capas claras");
    assertThat(parsed.confidence()).isEqualByComparingTo("0.83");
  }

  @Test
  void aMissingJustificationOrConfidenceIsRejected() throws Exception {
    var noJustification = mapper.readTree("{\"tests\":60,\"justification\":{},\"confidence\":0.5}");
    var noConfidence = mapper.readTree("{\"tests\":60,\"justification\":{\"tests\":\"ok\"}}");

    assertThatThrownBy(() -> ExplainedEvaluatorPrompt.parse(noJustification, Set.of("tests")))
        .hasMessageContaining("justificación");
    assertThatThrownBy(() -> ExplainedEvaluatorPrompt.parse(noConfidence, Set.of("tests")))
        .hasMessageContaining("confianza");
  }
}
