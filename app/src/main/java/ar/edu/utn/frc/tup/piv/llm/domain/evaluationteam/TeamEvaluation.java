package ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** La evaluación completa de un miembro del equipo (A o B): un veredicto por
 * dimensión de la rúbrica.
 * @param verdicts veredicto por clave de dimensión, en el orden de la rúbrica */
public record TeamEvaluation(Map<String, DimensionVerdict> verdicts) {
  /** Copia defensiva e inmutable; exige al menos una dimensión. */
  public TeamEvaluation {
    if (verdicts == null || verdicts.isEmpty()) {
      throw new IllegalArgumentException("La evaluación necesita al menos una dimensión");
    }
    verdicts.forEach((key, verdict) -> {
      if (verdict == null || !key.equals(verdict.dimension())) {
        throw new IllegalArgumentException("El veredicto de " + key + " no corresponde a esa dimensión");
      }
    });
    verdicts = Collections.unmodifiableMap(new LinkedHashMap<>(verdicts));
  }

  /** @param list veredictos, uno por dimensión
   * @return la evaluación, en el orden de la lista
   * @throws IllegalArgumentException si una dimensión se repite */
  public static TeamEvaluation of(List<DimensionVerdict> list) {
    Map<String, DimensionVerdict> byKey = new LinkedHashMap<>();
    for (DimensionVerdict verdict : list) {
      if (byKey.put(verdict.dimension(), verdict) != null) {
        throw new IllegalArgumentException("La dimensión " + verdict.dimension() + " está repetida");
      }
    }
    return new TeamEvaluation(byKey);
  }

  /** @return las claves de dimensión evaluadas */
  public Set<String> dimensions() {
    return verdicts.keySet();
  }
}
