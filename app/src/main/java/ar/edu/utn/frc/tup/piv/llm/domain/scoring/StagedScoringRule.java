package ar.edu.utn.frc.tup.piv.llm.domain.scoring;

import ar.edu.utn.frc.tup.piv.llm.domain.ScoreMedian;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CaseStability;
import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringDecision.Doubtful;
import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringDecision.Insufficient;
import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringDecision.NeedMore;
import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringDecision.Scored;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/** Regla escalonada de puntuación, pura (ver los comentarios).
 * @param initialCalls llamadas de la primera tanda (con escalón, 2 o más)
 * @param maxCalls tope de llamadas, inválidas incluidas
 * @param agreementFinal diferencia máxima entre notas finales (1ª tanda)
 * @param agreementDimension diferencia máxima por dimensión (1ª tanda)
 * @param doubtSpread dispersión por dimensión que vuelve dudosa la nota */
// Cómo decide:
//  1. Se lanzan initialCalls. Si las válidas coinciden (nota final a
//     agreementFinal o menos, cada dimensión a agreementDimension o menos),
//     la nota es su mediana.
//  2. Si no, se completa hasta maxCalls y se usa la mediana; si con todas
//     alguna dimensión se dispersa más de doubtSpread (CaseStability),
//     la nota es dudosa.
//  3. Una repetición inválida se reemplaza con otra llamada mientras
//     queden hasta maxCalls.
// Limitación documentada: la coincidencia mide dispersión, no verdad. Dos
// llamadas con 25 y 25 coinciden y no escalan aunque el modelo sea bimodal
// (25 u 85): eso solo se descubre con más llamadas, que mide la calibración.
// Modo fijo: con initialCalls == maxCalls no hay escalón; se hacen siempre
// todas las llamadas y se usa la mediana de las válidas (con una alcanza),
// que es la regla de la calibración anterior a esta clase.
public record StagedScoringRule(int initialCalls, int maxCalls, int agreementFinal,
    int agreementDimension, int doubtSpread) {

  /** Llamadas iniciales por defecto. */
  public static final int DEFAULT_INITIAL_CALLS = 2;
  /** Tope de llamadas por defecto. */
  public static final int DEFAULT_MAX_CALLS = 5;
  /** Acuerdo por defecto de la nota final. */
  public static final int DEFAULT_AGREEMENT_FINAL = 10;
  /** Acuerdo por defecto de cada dimensión. */
  public static final int DEFAULT_AGREEMENT_DIMENSION = 20;
  /** Dispersión por defecto que vuelve dudosa la nota: la misma que el acuerdo por
   * dimensión, así lo que coincide en la primera tanda nunca es dudoso. */
  public static final int DEFAULT_DOUBT_SPREAD = DEFAULT_AGREEMENT_DIMENSION;

  /** Tope sensato de llamadas por nota. */
  private static final int HARD_MAX_CALLS = 20;
  /** Válidas mínimas para comparar. */
  private static final int COMPARABLE = 2;
  /** Clave con la que se saca la mediana de las notas finales. */
  private static final String FINAL_KEY = "final";

  /** Rechaza parámetros incoherentes. */
  public StagedScoringRule {
    if (initialCalls < 1 || maxCalls < initialCalls || maxCalls > HARD_MAX_CALLS) {
      throw new IllegalArgumentException(
          "Se exige 1 <= initialCalls <= maxCalls <= " + HARD_MAX_CALLS);
    }
    if (initialCalls < maxCalls && initialCalls < COMPARABLE) {
      throw new IllegalArgumentException("Con escalón hacen falta al menos 2 llamadas iniciales");
    }
    if (agreementFinal < 0 || agreementDimension < 0 || doubtSpread < 0) {
      throw new IllegalArgumentException("Los umbrales de acuerdo y de duda no pueden ser negativos");
    }
  }

  /** @return la regla por defecto: 2 a 5 llamadas, final 10, dimensión 20,
   *     duda con dispersión mayor que 20 */
  public static StagedScoringRule defaults() {
    return new StagedScoringRule(DEFAULT_INITIAL_CALLS, DEFAULT_MAX_CALLS, DEFAULT_AGREEMENT_FINAL,
        DEFAULT_AGREEMENT_DIMENSION, DEFAULT_DOUBT_SPREAD);
  }

  /** Modo fijo: siempre {@code calls} llamadas y la mediana de las válidas.
   * @param calls llamadas por nota, de 1 en adelante
   * @param doubtSpread dispersión por dimensión que marca el caso como dudoso
   * @return la regla sin escalón */
  public static StagedScoringRule fixed(int calls, int doubtSpread) {
    return new StagedScoringRule(calls, calls, DEFAULT_AGREEMENT_FINAL, DEFAULT_AGREEMENT_DIMENSION,
        doubtSpread);
  }

  /** @return true si no hay escalón: todas las llamadas se hacen de entrada */
  public boolean isFixed() {
    return initialCalls == maxCalls;
  }

  /** Una repetición válida.
   * @param dimensions nota de cada dimensión
   * @param finalScore nota final de esa repetición, o nulo si no la tiene */
  public record Repetition(Map<String, Integer> dimensions, Integer finalScore) {
    /** Copia defensiva de las dimensiones. */
    public Repetition {
      dimensions = Map.copyOf(dimensions);
    }
  }

  /** Decide qué sigue con lo que hay hasta ahora.
   * @param valid repeticiones válidas, en el orden en que se hicieron
   * @param callsMade llamadas hechas, válidas o no
   * @return pedir más, nota firme, nota dudosa o no hay con qué */
  public StagedScoringDecision decide(List<Repetition> valid, int callsMade) {
    if (callsMade < initialCalls) {
      return new NeedMore(initialCalls - callsMade);
    }
    int remaining = maxCalls - callsMade;
    int minValid = isFixed() ? 1 : COMPARABLE;
    if (valid.size() < minValid) {
      return remaining > 0 ? new NeedMore(Math.min(minValid - valid.size(), remaining))
          : new Insufficient(valid.size());
    }
    if (!isFixed() && valid.size() <= initialCalls) {
      if (agree(valid)) {
        return scored(valid, callsMade);
      }
      if (remaining > 0) {
        return new NeedMore(remaining);
      }
    }
    return resolved(valid, callsMade);
  }

  /** La misma decisión que {@link #decide} sobre notas ya guardadas: la
   * métrica no puede discrepar de la regla. Si la primera tanda coincide, el
   * caso es firme aunque la dispersión supere {@code doubtSpread}.
   * @param dimensions notas por dimensión de cada repetición válida guardada
   * @return true si la regla declaró dudoso el caso */
  public boolean isDoubtful(List<Map<String, Integer>> dimensions) {
    if (dimensions == null || dimensions.size() < COMPARABLE) {
      return false;
    }
    if (!isFixed() && dimensions.size() <= initialCalls
        && spreadAbove(dimensions, agreementDimension).isEmpty()) {
      return false;
    }
    return CaseStability.isUnstable(dimensions, doubtSpread);
  }

  private StagedScoringDecision resolved(List<Repetition> valid, int callsMade) {
    List<Map<String, Integer>> dimensions = dimensionsOf(valid);
    if (!CaseStability.isUnstable(dimensions, doubtSpread)) {
      return scored(valid, callsMade);
    }
    return new Doubtful(finalMedian(valid), dimensionMedian(dimensions), valid.size(),
        spreadAbove(dimensions, doubtSpread));
  }

  private Scored scored(List<Repetition> valid, int callsMade) {
    return new Scored(finalMedian(valid), dimensionMedian(dimensionsOf(valid)), callsMade,
        callsMade > initialCalls);
  }

  private boolean agree(List<Repetition> valid) {
    if (!spreadAbove(dimensionsOf(valid), agreementDimension).isEmpty()) {
      return false;
    }
    return !allHaveFinal(valid) || spread(valid.stream().map(Repetition::finalScore).toList()) <= agreementFinal;
  }

  private static boolean allHaveFinal(List<Repetition> valid) {
    return valid.stream().allMatch(repetition -> repetition.finalScore() != null);
  }

  private static Integer finalMedian(List<Repetition> valid) {
    if (!allHaveFinal(valid)) {
      return null;
    }
    List<Map<String, Integer>> finals = new ArrayList<>(valid.size());
    valid.forEach(repetition -> finals.add(Map.of(FINAL_KEY, repetition.finalScore())));
    return ScoreMedian.of(finals).get(FINAL_KEY);
  }

  private static Map<String, Integer> dimensionMedian(List<Map<String, Integer>> dimensions) {
    return ScoreMedian.of(dimensions);
  }

  private static List<Map<String, Integer>> dimensionsOf(List<Repetition> valid) {
    return valid.stream().map(Repetition::dimensions).toList();
  }

  private static int spread(List<Integer> values) {
    int min = Integer.MAX_VALUE;
    int max = Integer.MIN_VALUE;
    for (int value : values) {
      min = Math.min(min, value);
      max = Math.max(max, value);
    }
    return max - min;
  }

  /** @return dimensiones cuya dispersión supera el umbral, en orden alfabético */
  private static List<String> spreadAbove(List<Map<String, Integer>> dimensions, int threshold) {
    Map<String, List<Integer>> byDimension = new HashMap<>();
    dimensions.forEach(repetition -> repetition.forEach(
        (name, score) -> byDimension.computeIfAbsent(name, key -> new ArrayList<>()).add(score)));
    List<String> above = new ArrayList<>();
    for (String name : new TreeSet<>(byDimension.keySet())) {
      if (spread(byDimension.get(name)) > threshold) {
        above.add(name);
      }
    }
    return above;
  }
}
