package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIndexMode;
import org.junit.jupiter.api.Test;

class RagIndexPropertiesTest {

  @Test
  void appliesDefaultsForBothAndMotor() {
    RagIndexProperties properties = new RagIndexProperties(null, null);

    assertThat(properties.resolvedMode()).isEqualTo(RagIndexMode.BOTH);
    assertThat(properties.motor()).isEqualTo("postgres-fts");
  }

  @Test
  void resolvesTheConfiguredMode() {
    RagIndexProperties properties =
        new RagIndexProperties("lexical", new RagIndexProperties.Lexical("postgres-fts"));

    assertThat(properties.resolvedMode()).isEqualTo(RagIndexMode.LEXICAL);
  }

  // Registro 2026-11-17: el índice por idioma está apagado por defecto.
  @Test
  void theLexicalIndexByLanguageIsOffByDefault() {
    assertThat(new RagIndexProperties(null, null).lexicalByLanguage()).isFalse();
    assertThat(new RagIndexProperties("both", new RagIndexProperties.Lexical("postgres-fts"))
        .lexicalByLanguage()).isFalse();
  }

  // Encendido sin motor, conserva el interruptor y toma el motor por defecto.
  @Test
  void theSwitchSurvivesAMissingMotor() {
    RagIndexProperties properties =
        new RagIndexProperties("both", new RagIndexProperties.Lexical(null, true));

    assertThat(properties.lexicalByLanguage()).isTrue();
    assertThat(properties.motor()).isEqualTo("postgres-fts");
  }

  @Test
  void failsFastOnAnUnknownMode() {
    assertThatThrownBy(() -> new RagIndexProperties("magic", null))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
