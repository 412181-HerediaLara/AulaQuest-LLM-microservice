package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Idioma del índice léxico (registro 2026-11-17). */
class LexicalLanguageTest {

  @Test
  void theThreeLanguagesOfTheCorrectorAreRecognized() {
    assertThat(LexicalLanguage.fromIso("es")).isEqualTo(LexicalLanguage.ES);
    assertThat(LexicalLanguage.fromIso("en")).isEqualTo(LexicalLanguage.EN);
    assertThat(LexicalLanguage.fromIso(" PT ")).isEqualTo(LexicalLanguage.PT);
    assertThat(LexicalLanguage.EN.code()).isEqualTo("en");
  }

  // Revisión del PR #515: la configuración de texto sale de un solo lugar; el IT de corpus la
  // compara con la de la migración.
  @Test
  void eachLanguageHasItsPostgresTextConfiguration() {
    assertThat(LexicalLanguage.ES.textSearchConfig()).isEqualTo("spanish");
    assertThat(LexicalLanguage.EN.textSearchConfig()).isEqualTo("english");
    assertThat(LexicalLanguage.PT.textSearchConfig()).isEqualTo("portuguese");
  }

  // Sin idioma, o con uno que el índice no distingue, queda en español como hasta ahora.
  @Test
  void anyOtherLanguageIsSpanish() {
    assertThat(LexicalLanguage.fromIso(null)).isEqualTo(LexicalLanguage.ES);
    assertThat(LexicalLanguage.fromIso("")).isEqualTo(LexicalLanguage.ES);
    assertThat(LexicalLanguage.fromIso("fr")).isEqualTo(LexicalLanguage.ES);
  }
}
