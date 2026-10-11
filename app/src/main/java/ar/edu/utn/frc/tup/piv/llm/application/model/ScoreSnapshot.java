package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Nota total y puntaje por dimensión en un momento dado.
 * @param score nota total 0-100
 * @param dimensions puntaje 0-100 por clave de dimensión, en orden de rúbrica */
public record ScoreSnapshot(int score, Map<String, Integer> dimensions) {

  /** Copia las dimensiones conservando su orden. */
  public ScoreSnapshot {
    dimensions = Collections.unmodifiableMap(new LinkedHashMap<>(dimensions));
  }
}
