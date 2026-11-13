package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPdfExtractionException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpTitleKey;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Lee el texto de un manual: grupo, funcionalidad y cinco apartados.
 */
@Component
public class HelpManualParser {

  /** Largo máximo de un título dentro de un mensaje de error. */
  private static final int MAX_TITLE_IN_MESSAGE = 80;

  /** Constructor sin estado. */
  HelpManualParser() {
    // Sin colaboradores: el armado de apartados es estático.
  }

  /**
   * Convierte las páginas extraídas en funcionalidades con sus apartados.
   *
   * @param pages páginas del PDF
   * @return funcionalidades en orden; vacío si no sigue la estructura
   * @throws HelpPdfExtractionException si una clave se repite
   */
  public List<HelpParsedFeature> parse(List<HelpExtractedPage> pages) {
    List<HelpParsedFeature> features = HelpManualWalker.walk(HelpManualPageLines.of(pages)).stream()
        .map(HelpManualDraft::toFeature)
        .filter(f -> !f.blocks().isEmpty()).toList();
    rejectDuplicates(features);
    return features;
  }

  private void rejectDuplicates(List<HelpParsedFeature> features) {
    Map<String, HelpParsedFeature> seen = new HashMap<>();
    Set<String> titles = new HashSet<>();
    for (HelpParsedFeature feature : features) {
      HelpParsedFeature first = seen.putIfAbsent(feature.featureNumber(), feature);
      if (first != null) {
        throw new HelpPdfExtractionException(duplicateMessage(first, feature));
      }
      if (!titles.add(HelpTitleKey.of(feature.featureTitle()))) {
        throw new HelpPdfExtractionException("Título repetido en el manual: " + shorten(feature.featureTitle()));
      }
    }
  }

  // El mensaje se guarda como motivo del fallo (500 caracteres): títulos acotados.
  private static String duplicateMessage(HelpParsedFeature first, HelpParsedFeature second) {
    return "La funcionalidad " + second.featureNumber() + " aparece dos veces: «" + shorten(first.featureTitle())
        + "» (página " + first.pageNumber() + ") y «" + shorten(second.featureTitle()) + "» (página "
        + second.pageNumber() + "). Cada número debe ser único. Si el manual tiene índice, puede que sus líneas se"
        + " lean como funcionalidades: revisá que ningún título quede cortado en dos líneas.";
  }

  private static String shorten(String title) {
    return title.length() <= MAX_TITLE_IN_MESSAGE ? title : title.substring(0, MAX_TITLE_IN_MESSAGE) + "…";
  }
}
