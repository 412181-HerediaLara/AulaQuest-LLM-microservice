package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpFeatureRef;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpSearchResult;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Funcionalidades de un manual ordenadas por su mejor similitud.
 */
final class HelpFeatureRanking {

  /** Mejor resultado de cada funcionalidad. */
  private final Map<String, HelpSearchResult> bestByFeature = new LinkedHashMap<>();

  private HelpFeatureRanking(List<HelpSearchResult> hits) {
    hits.stream()
        .sorted((a, b) -> Double.compare(b.similarity(), a.similarity()))
        .forEach(hit -> bestByFeature.putIfAbsent(hit.section().featureNumber(), hit));
  }

  /**
   * Arma el ranking.
   *
   * @param hits bloques recuperados por la búsqueda
   * @return ranking de funcionalidades
   */
  static HelpFeatureRanking of(List<HelpSearchResult> hits) {
    return new HelpFeatureRanking(hits);
  }

  /**
   * Indica si la mejor funcionalidad alcanza el umbral.
   *
   * @param threshold similitud mínima
   * @return true si hay una funcionalidad relevante
   */
  boolean isRelevant(double threshold) {
    return !bestByFeature.isEmpty() && best().similarity() >= threshold;
  }

  /**
   * Indica si una funcionalidad es la mejor del ranking.
   *
   * @param featureNumber clave de funcionalidad
   * @return true si es la primera
   */
  boolean isBest(String featureNumber) {
    return !bestByFeature.isEmpty() && best().section().featureNumber().equals(featureNumber);
  }

  /**
   * Indica si la mejor funcionalidad supera con claridad a otra.
   *
   * @param featureNumber clave de la otra funcionalidad
   * @param margin ventaja mínima de similitud
   * @return true si la mejor le gana por al menos el margen (o la otra no apareció)
   */
  boolean beatsClearly(String featureNumber, double margin) {
    HelpSearchResult other = bestByFeature.get(featureNumber);
    return other == null || best().similarity() - other.similarity() >= margin;
  }

  /**
   * Resultado de la mejor funcionalidad.
   *
   * @return primer resultado del ranking
   */
  HelpSearchResult best() {
    return bestByFeature.values().iterator().next();
  }

  /**
   * Funcionalidades casi tan buenas como la mejor.
   *
   * @param margin diferencia máxima de similitud con la mejor
   * @param threshold similitud mínima
   * @param max cantidad máxima
   * @return candidatas, la mejor primero
   */
  List<HelpFeatureRef> closeCandidates(double margin, double threshold, int max) {
    double top = best().similarity();
    return bestByFeature.values().stream()
        .filter(hit -> hit.equals(best()) || (top - hit.similarity() <= margin && hit.similarity() >= threshold))
        .limit(max)
        .map(hit -> new HelpFeatureRef(
            hit.section().groupNumber(), hit.section().groupTitle(),
            hit.section().featureNumber(), hit.section().featureTitle()))
        .toList();
  }
}
