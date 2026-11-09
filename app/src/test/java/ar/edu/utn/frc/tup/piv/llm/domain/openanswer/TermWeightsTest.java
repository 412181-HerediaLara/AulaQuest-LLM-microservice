package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TermWeightsTest {

  @Test
  void aTermInFewerSentencesWeighsMore() {
    Map<String, Double> weights = TermWeights.inverseFrequency(
        Arrays.asList("El sistema guarda datos. El sistema usa idempotencia.", null, "Otro sistema."),
        List.of("sistema", "idempotencia", "ausente"), TermAnalyzer.SPANISH);

    assertThat(weights.get("sistema")).isEqualTo(Math.log(2));
    assertThat(weights.get("idempotencia")).isEqualTo(Math.log(4));
    assertThat(weights.get("ausente")).isEqualTo(weights.get("idempotencia"));
  }

  @Test
  void withoutTextsEveryTermWeighsTheSame() {
    assertThat(TermWeights.inverseFrequency(List.of(), List.of("uno", "dos"), TermAnalyzer.SPANISH))
        .containsEntry("uno", Math.log(2)).containsEntry("dos", Math.log(2));
  }

  // El peso solo corre con respuesta modelo; la polaridad sale de ella o, sin ella, del material.
  @Test
  void theRulesWeighOnlyWithAModelAnswerAndReadThePolarityFromItsSource() {
    List<String> material = List.of("El servidor no guarda estado.");
    List<String> terms = List.of("servidor", "guarda", "estado");

    CoverageRules withoutModel = CoverageRules.of(true, true, null, material, terms, TermAnalyzer.SPANISH);
    CoverageRules withModel = CoverageRules.of(true, true, "El servidor guarda estado.", material, terms,
        TermAnalyzer.SPANISH);
    CoverageRules off = CoverageRules.of(false, false, "El servidor guarda estado.", material, terms,
        TermAnalyzer.SPANISH);

    assertThat(withoutModel.weights()).isEmpty();
    assertThat(withoutModel.referencePolarity().negated()).containsExactlyInAnyOrder("guarda", "estado");
    assertThat(withModel.weights()).containsOnlyKeys(terms);
    assertThat(withModel.referencePolarity().negated()).isEmpty();
    assertThat(off).isEqualTo(CoverageRules.NONE);
    assertThatNullPointerException().isThrownBy(() -> new CoverageRules(false, null, Map.of()));
  }
}
