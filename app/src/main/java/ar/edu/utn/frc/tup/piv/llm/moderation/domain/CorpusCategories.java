package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** Las 12 categorías del corpus y la severidad de cada una. El ADMIN no las
 * inventa ni cambia la severidad de una categoría entera: eso es política y lo
 * decide la calibración (MOD-H10). */
public final class CorpusCategories {

  /** Severidad de cada categoría. */
  private static final Map<String, ModerationSeverity> SEVERITY = Map.ofEntries(
      Map.entry("scunthorpe", ModerationSeverity.BAJA),
      Map.entry("benign_trigger", ModerationSeverity.BAJA),
      Map.entry("self_directed", ModerationSeverity.BAJA),
      Map.entry("colloquial", ModerationSeverity.BAJA),
      Map.entry("colloquial_context", ModerationSeverity.BAJA),
      Map.entry("insult", ModerationSeverity.MEDIA),
      Map.entry("insult_context", ModerationSeverity.MEDIA),
      Map.entry("obfuscated_insult", ModerationSeverity.MEDIA),
      Map.entry("threat", ModerationSeverity.ALTA),
      Map.entry("threat_insult", ModerationSeverity.ALTA),
      Map.entry("coercion", ModerationSeverity.ALTA),
      Map.entry("hate", ModerationSeverity.ALTA));

  /** Categorías que nunca pueden quedar en severidad baja. */
  private static final Set<String> PROTECTED =
      Set.of("threat", "threat_insult", "coercion", "hate");

  private CorpusCategories() {
  }

  /** @param category nombre de la categoría
   * @return true si es una de las 12 del corpus */
  public static boolean isKnown(String category) {
    return SEVERITY.containsKey(category);
  }

  /** @param category categoría conocida
   * @return la severidad que le corresponde */
  public static ModerationSeverity severityOf(String category) {
    return SEVERITY.get(category);
  }

  /** @param category nombre de la categoría
   * @return true si no puede quedar en severidad baja */
  public static boolean isProtected(String category) {
    return PROTECTED.contains(category);
  }

  /** @return las categorías en orden alfabético */
  public static List<String> names() {
    return SEVERITY.keySet().stream().sorted().toList();
  }
}
