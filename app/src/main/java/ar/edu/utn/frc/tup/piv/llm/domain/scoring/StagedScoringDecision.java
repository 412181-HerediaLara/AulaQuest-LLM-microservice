package ar.edu.utn.frc.tup.piv.llm.domain.scoring;

import java.util.List;
import java.util.Map;

/** Lo que decide {@link StagedScoringRule} con las repeticiones que hay hasta
 * ahora: pedir más llamadas, dar la nota, declararla dudosa o rendirse. */
public sealed interface StagedScoringDecision {

  /** Hacen falta más llamadas.
   * @param calls cuántas llamadas más lanzar, siempre positivo */
  record NeedMore(int calls) implements StagedScoringDecision { }

  /** Nota firme.
   * @param score nota final (mediana de las notas finales de las repeticiones
   *     válidas), o nulo si las repeticiones no traen nota final
   * @param dimensions mediana por dimensión
   * @param calls llamadas hechas, válidas o no
   * @param escalated true si hubo que pasar de las llamadas iniciales */
  record Scored(Integer score, Map<String, Integer> dimensions, int calls, boolean escalated)
      implements StagedScoringDecision {
    /** Copia defensiva e inmutable de las dimensiones. */
    public Scored {
      dimensions = Map.copyOf(dimensions);
    }
  }

  /** El modelo no coincide consigo mismo con el máximo de llamadas (lleva
   * igual la mediana, que la calibración guarda con el caso inestable).
   * @param score mediana de las notas finales, o nulo
   * @param dimensions mediana por dimensión
   * @param repetitions repeticiones válidas con las que se decidió
   * @param disagreeingDimensions dimensiones sobre el umbral, ordenadas */
  record Doubtful(Integer score, Map<String, Integer> dimensions, int repetitions,
      List<String> disagreeingDimensions) implements StagedScoringDecision {
    /** Copias defensivas e inmutables. */
    public Doubtful {
      dimensions = Map.copyOf(dimensions);
      disagreeingDimensions = List.copyOf(disagreeingDimensions);
    }
  }

  /** No quedan llamadas y no hay repeticiones válidas suficientes.
   * @param validRepetitions válidas que se juntaron */
  record Insufficient(int validRepetitions) implements StagedScoringDecision { }
}
