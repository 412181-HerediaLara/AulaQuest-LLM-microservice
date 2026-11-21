package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPublishReport;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Lee el texto de un manual: grupo, funcionalidad y cinco apartados.
 */
@Component
public class HelpManualParser {

  /** Constructor sin estado. */
  HelpManualParser() {
    // Sin colaboradores: el armado de apartados es estático.
  }

  /**
   * Convierte las páginas extraídas en funcionalidades con sus apartados.
   * Qué se publica lo deciden las reglas comunes ({@link HelpManualRules}).
   *
   * @param pages páginas del PDF
   * @return funcionalidades publicables y reporte
   */
  public HelpParsedManual parse(List<HelpExtractedPage> pages) {
    List<HelpManualDraft> drafts = HelpManualWalker.walk(HelpManualPageLines.of(pages));
    List<HelpManualRules.Occurrence<HelpParsedFeature>> occurrences = new ArrayList<>(drafts.size());
    for (HelpManualDraft draft : drafts) {
      HelpParsedFeature feature = draft.toFeature();
      occurrences.add(new HelpManualRules.Occurrence<>(feature.featureNumber(), feature.featureTitle(),
          feature.blocks().size(), null, feature.pageNumber(), feature));
    }
    List<HelpParsedFeature> features = new ArrayList<>();
    List<HelpPublishReport.Entry> entries = new ArrayList<>();
    for (HelpManualRules.Verdict<HelpParsedFeature> verdict : HelpManualRules.select(occurrences)) {
      if (verdict.published()) {
        features.add(verdict.occurrence().source());
        // Los avisos se piden al final, con el título ya completo.
        entries.addAll(drafts.get(verdict.index()).warnings());
      } else if (verdict.skipped() != null) {
        entries.add(verdict.skipped());
      }
    }
    return new HelpParsedManual(List.copyOf(features), List.of(), HelpManualRules.report(features.size(), 0, entries));
  }
}
