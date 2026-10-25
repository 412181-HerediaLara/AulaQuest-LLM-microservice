package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** Pregunta de decision tipada opcional para Jev.
 * @param key clave de la pregunta ({@code [a-z_]+})
 * @param instructions instruccion de la pregunta
 * @param criteria criterios de eleccion (>= 2 entradas)
 * @param state texto a decidir (mensaje del alumno) */
public record DecisionQuestion(
    String key,
    String instructions,
    Map<String, String> criteria,
    String state) {

  /** Patron que valida la clave de pregunta. */
  private static final java.util.regex.Pattern KEY_PATTERN =
      java.util.regex.Pattern.compile("[a-z_]+");

  /** Numero minimo de criterios requeridos. */
  private static final int MIN_CRITERIA = 2;

  /** Valida los campos y copia los criterios conservando el orden. */
  public DecisionQuestion {
    if (key == null || !KEY_PATTERN.matcher(key).matches()) {
      throw new IllegalArgumentException("key debe ser no nula y coincidir con [a-z_]+");
    }
    if (instructions == null || instructions.isBlank()) {
      throw new IllegalArgumentException("instructions es obligatorio");
    }
    if (criteria == null || criteria.size() < MIN_CRITERIA) {
      throw new IllegalArgumentException("criteria debe tener al menos " + MIN_CRITERIA + " entradas");
    }
    for (String criteriaKey : criteria.keySet()) {
      if (criteriaKey == null || criteriaKey.isBlank()) {
        throw new IllegalArgumentException("las claves de criteria no pueden ser vacías");
      }
    }
    if (state == null || state.isBlank()) {
      throw new IllegalArgumentException("state es obligatorio");
    }
    criteria = Collections.unmodifiableMap(new LinkedHashMap<>(criteria));
    Objects.requireNonNull(criteria);
  }
}
