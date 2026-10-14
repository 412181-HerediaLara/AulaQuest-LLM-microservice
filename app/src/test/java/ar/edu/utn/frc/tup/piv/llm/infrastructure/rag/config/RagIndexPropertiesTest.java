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

  @Test
  void failsFastOnAnUnknownMode() {
    assertThatThrownBy(() -> new RagIndexProperties("magic", null))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
