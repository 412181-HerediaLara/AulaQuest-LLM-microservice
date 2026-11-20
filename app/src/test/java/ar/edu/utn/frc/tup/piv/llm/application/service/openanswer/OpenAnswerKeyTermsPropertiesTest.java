package ar.edu.utn.frc.tup.piv.llm.application.service.openanswer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;

class OpenAnswerKeyTermsPropertiesTest {

  @Test
  void withoutValuesTheNewRulesApply() {
    var properties = new OpenAnswerKeyTermsProperties(null, null);

    assertThat(properties.materialTermsOrDefault()).isZero();
    assertThat(properties.excludesStatementTerms()).isTrue();
    assertThat(properties.countsStatementTermsWhenCovered()).isTrue();
  }

  // Registro 2026-11-16: el enunciado condicional se puede apagar.
  @Test
  void theConditionalStatementCanBeTurnedOff() {
    var properties = new OpenAnswerKeyTermsProperties(null, null, false);

    assertThat(properties.countsStatementTermsWhenCovered()).isFalse();
    assertThat(properties.excludesStatementTerms()).isTrue();
  }

  @Test
  void theFormerRulesCanBeConfigured() {
    var properties = new OpenAnswerKeyTermsProperties(10, false);

    assertThat(properties.materialTermsOrDefault()).isEqualTo(10);
    assertThat(properties.excludesStatementTerms()).isFalse();
  }

  @Test
  void aNegativeLimitStopsTheService() {
    assertThatIllegalArgumentException().isThrownBy(() -> new OpenAnswerKeyTermsProperties(-1, true));
  }

  // Registro 2026-11-19: sin valor, la respuesta modelo aporta todos sus términos; los constructores de antes
  // conservan el tope.
  @Test
  void withoutValueTheReferenceTermsHaveNoCapButTheOldConstructorsKeepIt() {
    assertThat(new OpenAnswerKeyTermsProperties(null, null, null, null).unlimitsReferenceTerms()).isTrue();
    assertThat(new OpenAnswerKeyTermsProperties(null, null, null, false).unlimitsReferenceTerms()).isFalse();
    assertThat(new OpenAnswerKeyTermsProperties(null, null, null).unlimitsReferenceTerms()).isFalse();
    assertThat(new OpenAnswerKeyTermsProperties(null, null).unlimitsReferenceTerms()).isFalse();
  }
}
