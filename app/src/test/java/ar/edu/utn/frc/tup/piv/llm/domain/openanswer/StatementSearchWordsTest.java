package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Palabras del enunciado con las que se busca el material (registro 2026-11-14). */
class StatementSearchWordsTest {

  // "hace" no es palabra vacía para el índice spanish y traía una clase que dice "hacer".
  @Test
  void theQuestionWordsAreLeftOut() {
    assertThat(StatementSearchWords.of("¿Qué hace Asynchronous UpDownCounter?"))
        .isEqualTo("Asynchronous UpDownCounter");
    assertThat(StatementSearchWords.of("¿Cuáles son las Four Golden Signals?"))
        .isEqualTo("Four Golden Signals");
  }

  // Las de contenido quedan escritas como en el enunciado: el índice compara con tildes.
  @Test
  void theContentWordsKeepTheirAccentsAndCase() {
    assertThat(StatementSearchWords.of("Explicá el análisis de una pila"))
        .isEqualTo("Explicá análisis pila");
  }

  // Las palabras vacías de los tres idiomas: el índice es uno solo.
  @Test
  void englishAndPortugueseStopwordsAreLeftOutToo() {
    assertThat(StatementSearchWords.of("What is the purpose of a load balancer?"))
        .isEqualTo("purpose load balancer");
    assertThat(StatementSearchWords.of("Qual é a função do balanceador?"))
        .isEqualTo("função balanceador");
  }

  // Si no queda ninguna, se busca con el enunciado: mejor algo que nada.
  @Test
  void aStatementWithOnlyStopwordsIsKeptAsIs() {
    assertThat(StatementSearchWords.of("¿Qué es el de la?")).isEqualTo("¿Qué es el de la?");
    assertThat(StatementSearchWords.of("¿?")).isEqualTo("¿?");
  }

  @Test
  void aMissingStatementIsReturnedAsIs() {
    assertThat(StatementSearchWords.of(null)).isNull();
    assertThat(StatementSearchWords.of("  ")).isEqualTo("  ");
  }
}
