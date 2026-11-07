package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Vuelca a un archivo lo que el parser entiende del manual real; solo si se pasa -Dhelp.dump=ruta. */
class HelpAdminManualDiagnosticTest {

  @Test
  void dumpsWhatTheParserUnderstands() throws IOException {
    String target = System.getProperty("help.dump");
    if (target == null) {
      return;
    }
    StringBuilder report = new StringBuilder();
    for (boolean blank : new boolean[] {true, false}) {
      byte[] pdf = HelpManualPdfFixture.pdf(HelpManualPdfFixture.adminManualText(), blank);
      List<HelpExtractedPage> pages = new HelpPdfExtractor().extractPages(pdf);
      List<HelpParsedFeature> features = new HelpManualParser().parse(pages);
      report.append("##### blank-lines-kept=").append(blank).append(" pages=").append(pages.size())
          .append(" features=").append(features.size()).append('\n');
      for (HelpParsedFeature f : features) {
        report.append("== ").append(f.featureNumber()).append(" | ").append(f.groupNumber()).append(" | ")
            .append(f.groupTitle()).append(" | ").append(f.featureTitle()).append(" | p").append(f.pageNumber())
            .append(" | blocks=").append(f.blocks().keySet().stream().map(Enum::name).collect(Collectors.joining(",")))
            .append('\n');
        f.blocks().forEach((type, text) -> report.append("  [").append(type).append("]\n")
            .append(text.lines().map(l -> "    " + l).collect(Collectors.joining("\n"))).append('\n'));
      }
    }
    Files.writeString(Path.of(target), report.toString());
  }
}
