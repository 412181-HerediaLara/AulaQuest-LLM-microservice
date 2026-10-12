package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Coherencia de una versión de política (MOD-H10a): lo que decide en
 * producción no puede contradecir al mapa del corpus con el que se examina.
 * Dominio puro. */
public final class PolicyRules {

  /** Destino de las categorías del corpus que no son violación. */
  public static final String NOT_A_VIOLATION = "none";

  private PolicyRules() {
  }

  /** Cada categoría del corpus mapeada a la misma del proveedor debe tener la
   * misma severidad, "none" solo admite BAJA y el mapa de cada proveedor
   * repite la severidad que sale del corpus.
   * @param record versión a validar
   * @throws PolicyRuleViolation si alguna regla no se cumple */
  public static void validate(PolicyRecord record) {
    Map<String, ModerationSeverity> derived = deriveProviderSeverities(record.corpus());
    for (Map<String, ModerationSeverity> byCategory : record.policy().categories().values()) {
      byCategory.forEach((category, severity) -> {
        ModerationSeverity expected = derived.get(category.toUpperCase(Locale.ROOT));
        if (expected != null && expected != severity) {
          throw invalid("provider_category_mismatch",
              "El mapa del proveedor contradice al corpus en " + category);
        }
      });
    }
  }

  private static Map<String, ModerationSeverity> deriveProviderSeverities(
      PolicyRecord.Corpus corpus) {
    Map<String, ModerationSeverity> derived = new HashMap<>();
    corpus.categoryMap().forEach((category, target) -> {
      ModerationSeverity severity = corpus.policy().get(category);
      if (severity == null) {
        throw invalid("category_map_unknown_category",
            "El mapa nombra una categoría que el corpus no tiene: " + category);
      }
      if (NOT_A_VIOLATION.equals(target)) {
        requireLow(category, severity);
        return;
      }
      ModerationSeverity previous = derived.putIfAbsent(target.toUpperCase(Locale.ROOT), severity);
      if (previous != null && previous != severity) {
        throw invalid("provider_category_not_unanimous",
            "Las categorías del corpus mapeadas a " + target + " no coinciden en severidad");
      }
    });
    return derived;
  }

  private static void requireLow(String category, ModerationSeverity severity) {
    if (severity != ModerationSeverity.BAJA) {
      throw invalid("none_must_be_low",
          "Una categoría que no es violación debe ser BAJA: " + category);
    }
  }

  private static PolicyRuleViolation invalid(String code, String message) {
    return new PolicyRuleViolation(PolicyRuleViolation.Kind.INVALID, code, message);
  }
}
