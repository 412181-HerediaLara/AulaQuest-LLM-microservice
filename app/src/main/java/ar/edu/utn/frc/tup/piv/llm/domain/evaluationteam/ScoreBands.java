package ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Rango de puntaje de cada nivel de una dimensión, derivado de las notas de
 * referencia de sus tres anclas. La nota de referencia es el centro típico del
 * nivel, no un valor fijo: el borde entre dos niveles contiguos es el punto
 * medio entre sus anclas (el mismo criterio con que la calibración por nivel
 * asigna una nota al ancla más cercana, con el empate para el nivel bajo).
 * @param low rango del nivel bajo, desde 0
 * @param medium rango del nivel medio
 * @param high rango del nivel alto, hasta 100
 * @param centers notas de referencia de bajo, medio y alto, en ese orden */
public record ScoreBands(Band low, Band medium, Band high, List<Integer> centers) {
  /** Puntaje mínimo posible. */
  private static final int MIN_SCORE = 0;
  /** Puntaje máximo posible. */
  private static final int MAX_SCORE = 100;
  /** Cantidad de anclas de una dimensión con niveles. */
  private static final int ANCHORS = 3;

  /** Rango inclusivo de puntajes de un nivel.
   * @param min puntaje mínimo del nivel
   * @param max puntaje máximo del nivel */
  public record Band(int min, int max) {
    /** @param score puntaje a revisar
     * @return {@code true} si cae dentro del rango */
    public boolean contains(int score) {
      return score >= min && score <= max;
    }

    /** @param score puntaje a corregir
     * @return el puntaje llevado al borde más cercano del rango */
    public int clamp(int score) {
      return Math.max(min, Math.min(max, score));
    }
  }

  /** @param anchorScores notas de referencia de las anclas, ascendentes: bajo,
   *     medio y alto
   * @return los rangos; vacío si no son tres anclas estrictamente crecientes
   *     (con menos no se sabe a qué nivel corresponde cada una) */
  public static Optional<ScoreBands> of(List<Integer> anchorScores) {
    if (anchorScores == null || anchorScores.size() != ANCHORS || anchorScores.stream().anyMatch(java.util.Objects::isNull)) {
      return Optional.empty();
    }
    int low = anchorScores.get(0);
    int medium = anchorScores.get(1);
    int high = anchorScores.get(2);
    if (low < MIN_SCORE || high > MAX_SCORE || low >= medium || medium >= high) {
      return Optional.empty();
    }
    int lowEdge = (low + medium) / 2;
    int highEdge = (medium + high) / 2;
    return Optional.of(new ScoreBands(new Band(MIN_SCORE, lowEdge), new Band(lowEdge + 1, highEdge),
        new Band(highEdge + 1, MAX_SCORE), List.of(low, medium, high)));
  }

  /** @param level nivel elegido por el evaluador
   * @return el rango de ese nivel */
  public Band bandOf(EvaluationLevel level) {
    return switch (level) {
      case LOW -> low;
      case MEDIUM -> medium;
      case HIGH -> high;
    };
  }

  /** @param level nivel elegido
   * @param score puntaje dado
   * @return el puntaje dentro del rango del nivel: el mismo si ya cae, o el
   *     borde más cercano si no */
  public int coerce(EvaluationLevel level, int score) {
    return bandOf(level).clamp(score);
  }

  /** @param key clave de la dimensión
   * @return la línea del prompt con los tres rangos y sus centros */
  public String line(String key) {
    return "- " + key + ": low " + describe(low, centers.get(0)) + ", medium " + describe(medium, centers.get(1))
        + ", high " + describe(high, centers.get(2)) + '\n';
  }

  private static String describe(Band band, int center) {
    return band.min() + " a " + band.max() + " (centro típico " + center + ")";
  }

  /** @param bands rangos por clave de dimensión, en el orden de la rúbrica
   * @return el bloque del prompt con los rangos de cada dimensión; vacío si no hay */
  public static String section(Map<String, ScoreBands> bands) {
    if (bands == null || bands.isEmpty()) {
      return "";
    }
    StringBuilder text = new StringBuilder("\nRANGOS DE PUNTAJE POR NIVEL (el puntaje va dentro del rango del nivel"
        + " que elegiste; la nota de referencia de cada ancla es el centro típico, no un valor fijo):\n");
    bands.forEach((key, band) -> text.append(band.line(key)));
    return text.toString();
  }
}
