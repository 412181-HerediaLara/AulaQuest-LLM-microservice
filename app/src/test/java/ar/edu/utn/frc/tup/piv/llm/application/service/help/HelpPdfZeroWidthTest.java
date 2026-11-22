package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import java.util.List;
import org.junit.jupiter.api.Test;

class HelpPdfZeroWidthTest {
  @Test
  void extractedPdfLinesRemoveInvisibleCharactersBeforeParsingSteps() {
    var pages = List.of(new HelpExtractedPage(1,
        "1. Cursos\n1.1 Crear curso\n3. Procedimiento\n1.\u200B Texto\n2.\uFEFF Otro paso"));
    var features = new HelpManualParser().parse(pages).features();
    assertThat(features).hasSize(1);
    assertThat(features.get(0).blocks().get(HelpBlockType.PROCEDIMIENTO))
        .contains("1. Texto", "2. Otro paso").doesNotContain("\u200B", "\uFEFF");
  }
}
