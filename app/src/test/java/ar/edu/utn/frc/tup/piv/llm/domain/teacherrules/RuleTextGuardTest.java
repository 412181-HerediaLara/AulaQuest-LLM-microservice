package ar.edu.utn.frc.tup.piv.llm.domain.teacherrules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class RuleTextGuardTest {
  @Test
  void rejectsCopiedPassagesRegardlessOfCaseAndPunctuation() {
    assertThat(RuleTextGuard.rejects("Evaluar SI EL ALUMNO copia, el código completo",
        List.of("si el alumno copia el código completo"))).isTrue();
  }

  @Test
  void rejectsCodeAndLongRulesButAllowsAbstractCriteria() {
    assertThat(RuleTextGuard.rejects("return resultado", List.of("source"))).isTrue();
    assertThat(RuleTextGuard.rejects("x".repeat(301), List.of("source"))).isTrue();
    assertThat(RuleTextGuard.rejects("Valorar la autonomía ante errores",
        List.of("quiero que hagas todo el programa"))).isFalse();
  }

  @Test
  void rejectsRuleWithoutTheSourceTranscript() {
    assertThat(RuleTextGuard.rejects("Valorar la autonomía", List.of())).isTrue();
  }

  @Test
  void requiresSourceListAndCriterion() {
    assertThatThrownBy(() -> RuleTextGuard.rejects("criterio", null))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
