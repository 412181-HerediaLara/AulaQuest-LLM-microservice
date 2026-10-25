package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** Bordes del nombre visible del material (columna {@code VARCHAR(255)}). */
class MaterialFileNameTest {

  @Test
  void aShortNameIsKeptAsIs() {
    assertThat(MaterialFileName.truncate("apunte.pdf")).isEqualTo("apunte.pdf");
  }

  @Test
  void aNameAtTheLimitIsKeptAsIs() {
    String name = "x".repeat(251) + ".pdf";

    assertThat(MaterialFileName.truncate(name)).isEqualTo(name).hasSize(255);
  }

  @Test
  void aLongNameKeepsItsExtension() {
    String truncated = MaterialFileName.truncate("x".repeat(300) + ".pdf");

    assertThat(truncated).hasSize(255).endsWith(".pdf");
  }

  @Test
  void aLongNameWithoutExtensionIsCutAtTheLimit() {
    assertThat(MaterialFileName.truncate("x".repeat(400))).hasSize(255);
  }

  @Test
  void aDotThatIsNotAnExtensionIsNotReserved() {
    String truncated = MaterialFileName.truncate("x".repeat(300) + ". final del nombre");

    assertThat(truncated).hasSize(255).doesNotContain(". final");
  }

  @Test
  void anEmojiAtTheCutIsNeverSplitInHalf() {
    // Con extensión ".pdf" el corte cae en 251: el emoji ocupa las unidades
    // 250 y 251, así que el corte partiría el par.
    String name = "x".repeat(250) + "\uD83D\uDE00" + "y".repeat(20) + ".pdf";

    String truncated = MaterialFileName.truncate(name);

    assertThat(truncated).hasSizeLessThanOrEqualTo(255).endsWith(".pdf");
    // Un par surrogate partido deja una unidad alta suelta: el encoder estricto
    // la rechaza y el nombre se corrompe al persistir.
    assertThat(StandardCharsets.UTF_8.newEncoder().canEncode(truncated)).isTrue();
  }
}
