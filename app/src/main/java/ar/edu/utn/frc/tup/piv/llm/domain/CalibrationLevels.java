package ar.edu.utn.frc.tup.piv.llm.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Veredicto de calibración por acuerdo de nivel: en vez de medir cuántos
 * puntos se aleja el modelo del docente, convierte cada nota al nivel de la
 * rúbrica (el ancla más cercana de su dimensión) y compara niveles. Una escala
 * con anclas de saltos grandes (25/60/90) hace que una lectura de nivel
 * distinta, razonable entre lectores, valga más de 20 puntos. */
public final class CalibrationLevels {
  /** Escala decimal del acuerdo (fracción 0-1). */
  private static final int AGREEMENT_SCALE = 4;

  /** Distancia centinela de una nota que el equipo dejó en duda. */
  private static final int DOUBT = -2;

  private CalibrationLevels() { }

  /** Nivel de una nota: posición (desde 0, del más bajo) del ancla más
   * cercana. En un empate gana el nivel más bajo.
   * @param score nota 0-100
   * @param anchors puntajes de ancla de la dimensión, en orden ascendente
   * @return índice del nivel */
  public static int levelOf(int score, List<Integer> anchors) {
    int best = 0;
    int bestGap = Integer.MAX_VALUE;
    for (int index = 0; index < anchors.size(); index++) {
      int gap = Math.abs(score - anchors.get(index));
      if (gap < bestGap) {
        best = index;
        bestGap = gap;
      }
    }
    return best;
  }

  /** Compara por nivel las notas del docente y del modelo.
   * @param human notas del docente por caso y dimensión
   * @param model notas del modelo, en el mismo orden
   * @param anchors puntajes de ancla por dimensión
   * @param worstFinalCase caso con el mayor desvío de nota final
   * @return el acuerdo, o {@code null} si nada es comparable */
  public static Outcome measure(List<Map<String, Integer>> human, List<Map<String, Integer>> model,
      Map<String, List<Integer>> anchors, int worstFinalCase) {
    return measure(human, model, anchors, worstFinalCase, Set.of());
  }

  // Un caso en duda cuenta en el total de notas pero nunca como acierto y no
  // aporta distancia: el equipo no puso nota.
  /** @param human notas del docente por caso y dimensión
   * @param model notas del modelo, en el mismo orden
   * @param anchors puntajes de ancla por dimensión
   * @param worstFinalCase caso con el mayor desvío de nota final
   * @param doubtfulCases casos (desde 1) en que el equipo declaró duda
   * @return el acuerdo, o {@code null} si nada es comparable */
  public static Outcome measure(List<Map<String, Integer>> human, List<Map<String, Integer>> model,
      Map<String, List<Integer>> anchors, int worstFinalCase, Set<Integer> doubtfulCases) {
    if (anchors == null || human == null || model == null) {
      return null;
    }
    List<Note> notes = new ArrayList<>();
    for (int index = 0; index < Math.min(human.size(), model.size()); index++) {
      notes.addAll(notesOf(index + 1, human.get(index), model.get(index), anchors,
          doubtfulCases.contains(index + 1)));
    }
    return notes.isEmpty() ? null : outcomeOf(notes, worstFinalCase);
  }

  // Las notas comparables de un caso; en duda, ninguna aporta distancia.
  private static List<Note> notesOf(int caseNumber, Map<String, Integer> human, Map<String, Integer> model,
      Map<String, List<Integer>> anchors, boolean doubtful) {
    List<Note> notes = new ArrayList<>();
    for (var entry : human.entrySet()) {
      int distance = distance(entry.getValue(), model.get(entry.getKey()), anchors.get(entry.getKey()));
      if (distance >= 0) {
        notes.add(new Note(caseNumber, entry.getKey(), doubtful ? DOUBT : distance));
      }
    }
    return notes;
  }

  private static Outcome outcomeOf(List<Note> notes, int worstFinalCase) {
    Note worst = notes.stream().filter(note -> note.distance() != DOUBT)
        .reduce((first, next) -> next.distance() > first.distance() ? next : first)
        .orElse(new Note(0, null, 0));
    long agreed = notes.stream().filter(note -> note.distance() == 0).count();
    BigDecimal agreement = BigDecimal.valueOf(agreed)
        .divide(BigDecimal.valueOf(notes.size()), AGREEMENT_SCALE, RoundingMode.HALF_UP);
    int doubts = (int) notes.stream().filter(note -> note.distance() == DOUBT)
        .map(Note::caseNumber).distinct().count();
    return new Outcome(agreement, worst.distance(), worst.caseNumber(), worst.dimension(), worstFinalCase,
        doubts);
  }

  private record Note(int caseNumber, String dimension, int distance) { }

  // Distancia en niveles entre dos notas, o -1 si no es comparable.
  private static int distance(int human, Integer model, List<Integer> scale) {
    if (scale == null || scale.size() < 2 || model == null) {
      return -1;
    }
    return Math.abs(levelOf(model, scale) - levelOf(human, scale));
  }

  /** @param agreement fracción (0-1) de notas con el mismo nivel que el docente
   * @param maxDistance mayor distancia de nivel de una nota
   * @param distanceCase caso (desde 1) de esa mayor distancia
   * @param distanceDimension dimensión de esa mayor distancia
   * @param worstFinalCase caso (desde 1) con el mayor desvío de nota final
   * @param doubtfulCases casos en que el equipo declaró duda, sin acierto */
  public record Outcome(BigDecimal agreement, int maxDistance, int distanceCase,
      String distanceDimension, int worstFinalCase, int doubtfulCases) {
    /** @param agreementParam fracción de notas con el mismo nivel
     * @param distanceParam mayor distancia de nivel de una nota
     * @param caseParam caso de esa mayor distancia
     * @param dimensionParam dimensión de esa mayor distancia
     * @param worstParam caso con el mayor desvío de nota final */
    public Outcome(BigDecimal agreementParam, int distanceParam, int caseParam, String dimensionParam,
        int worstParam) {
      this(agreementParam, distanceParam, caseParam, dimensionParam, worstParam, 0);
    }
  }

  /** Condiciones del veredicto por niveles (`llm.calibration.verdict.levels`).
   * @param minAgreement acuerdo exacto de nivel mínimo, fracción 0-1
   * @param maxLevelDistance mayor distancia de nivel tolerada en una nota
   * @param maxCaseFinalError mayor desvío permitido de la nota final de un
   *     caso, en puntos */
  public record Rule(BigDecimal minAgreement, int maxLevelDistance, int maxCaseFinalError) {
    /** Rechaza condiciones fuera de rango. */
    public Rule {
      if (minAgreement == null || minAgreement.signum() < 0 || minAgreement.compareTo(BigDecimal.ONE) > 0
          || maxLevelDistance < 0 || maxCaseFinalError < 0) {
        throw new IllegalArgumentException("Level rule values out of range");
      }
    }

    /** @param outcome lo medido
     * @param caseFinalError mayor desvío de nota final de un caso
     * @return si se cumplen las tres condiciones a la vez */
    public boolean met(Outcome outcome, BigDecimal caseFinalError) {
      return outcome.agreement().compareTo(minAgreement) >= 0
          && outcome.maxDistance() <= maxLevelDistance
          && caseFinalError.compareTo(BigDecimal.valueOf(maxCaseFinalError)) <= 0;
    }
  }
}
