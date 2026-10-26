package ar.edu.utn.frc.tup.piv.llm.provider.spi;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** Pregunta de decision tipada para {@code /alpha/decisions}.
 * @param state texto a decidir (mensaje del alumno)
 * @param questionKey clave de la pregunta ({@code [a-z_]+})
 * @param instructions instruccion de la pregunta
 * @param criteria criterios de eleccion ({@code >= 2} entradas) */
public record DecisionRequest(
    String state,
    String questionKey,
    String instructions,
    Map<String, String> criteria) {

  /** Patron que valida la clave de pregunta. */
  private static final java.util.regex.Pattern KEY_PATTERN =
      java.util.regex.Pattern.compile("[a-z_]+");

  /** Numero minimo de criterios requeridos. */
  private static final int MIN_CRITERIA = 2;

  /** Valida los campos y copia los criterios conservando el orden. */
  public DecisionRequest {
    if (state == null || state.isBlank()) {
      throw new IllegalArgumentException("state es obligatorio");
    }
    if (questionKey == null || !KEY_PATTERN.matcher(questionKey).matches()) {
      throw new IllegalArgumentException("questionKey debe ser no nulo y coincidir con [a-z_]+");
    }
    if (instructions == null || instructions.isBlank()) {
      throw new IllegalArgumentException("instructions es obligatorio");
    }
    if (criteria == null || criteria.size() < MIN_CRITERIA) {
      throw new IllegalArgumentException("criteria debe tener al menos " + MIN_CRITERIA + " entradas");
    }
    for (String criteriaKey : criteria.keySet()) {
      if (criteriaKey == null || criteriaKey.isBlank()) {
        throw new IllegalArgumentException("las claves de criteria no pueden ser vacias");
      }
    }
    criteria = Collections.unmodifiableMap(new LinkedHashMap<>(criteria));
    Objects.requireNonNull(criteria);
  }
}
