package ar.edu.utn.frc.tup.piv.llm.domain.rules;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Nota calculada por el motor de reglas.
 * @param overall puntaje agregado de 0 a 100, sin las excluidas
 * @param dimensions puntaje por clave; una desconocida sale con 0
 * @param justifications explicación breve por clave, hasta 280 caracteres
 * @param evidence checklist de señales observadas por clave medida
 * @param notes marcas, dimensiones excluidas y versión de las reglas
 */
public record RulesEvaluation(
    int overall,
    Map<String, Integer> dimensions,
    Map<String, String> justifications,
    Map<String, List<EvidenceItem>> evidence,
    RulesNotes notes) {

  /** Copia defensiva de los mapas, conservando el orden de la rúbrica. */
  public RulesEvaluation {
    dimensions = Collections.unmodifiableMap(new LinkedHashMap<>(dimensions));
    justifications = Collections.unmodifiableMap(new LinkedHashMap<>(justifications));
    evidence = Collections.unmodifiableMap(new LinkedHashMap<>(evidence));
  }
}
