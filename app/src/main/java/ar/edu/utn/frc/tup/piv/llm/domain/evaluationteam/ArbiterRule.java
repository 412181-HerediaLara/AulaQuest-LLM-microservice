package ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam;

/** Regla vigente de la rúbrica o de una skill que el árbitro puede citar para
 * decidir un desacuerdo.
 * @param id identificador de la regla, único entre las que recibe el árbitro
 * @param dimension dimensión a la que aplica; {@code null} si aplica a todas
 * @param text enunciado de la regla */
public record ArbiterRule(String id, String dimension, String text) {
  /** Exige identificador y enunciado. */
  public ArbiterRule {
    if (id == null || id.isBlank()) {
      throw new IllegalArgumentException("La regla necesita un identificador");
    }
    if (text == null || text.isBlank()) {
      throw new IllegalArgumentException("La regla " + id + " necesita su enunciado");
    }
    id = id.strip();
    dimension = normalized(dimension);
  }

  private static String normalized(String raw) {
    return raw == null || raw.isBlank() ? noDimension() : raw.strip();
  }

  private static String noDimension() {
    return java.util.Optional.<String>empty().orElse(null);
  }

  /** @param key clave de dimensión
   * @return si la regla se puede aplicar a esa dimensión */
  public boolean appliesTo(String key) {
    return dimension == null || dimension.equals(key);
  }
}
