package ar.edu.utn.frc.tup.piv.llm.domain.parameter;

import java.util.Objects;

/** @param key clave, siempre con prefijo {@code t07.}
 * @param type quién puede fijarlo
 * @param valueType tipo del valor
 * @param defaultValue el mismo valor que usa el código si nadie lo fija
 * @param range límites permitidos, sin límite si un extremo es nulo
 * @param readiness si el código ya lee el valor publicado */
public record DeclaredParameter(String key, Type type, ValueType valueType,
    Object defaultValue, Range range, Readiness readiness) {

  /** Prefijo exclusivo de Tema 07. */
  public static final String PREFIX = "t07.";

  /** Quién fija el parámetro. */
  public enum Type {
    /** Un valor para toda la plataforma. */
    SYSTEM,
    /** Un valor por cohorte. */
    COURSE
  }

  /** Tipo del valor. */
  public enum ValueType {
    /** Entero. */
    INTEGER,
    /** Decimal. */
    DECIMAL,
    /** Booleano. */
    BOOLEAN,
    /** Texto. */
    STRING,
    /** Objeto JSON. */
    OBJECT,
    /** Lista JSON. */
    ARRAY
  }

  /** Si el código de Tema 07 ya lee el valor. */
  public enum Readiness {
    /** El código ya lo aplica. */
    READY,
    /** Declarado, todavía sin lector en el código. */
    PLANNED
  }

  /** Límites inclusivos de un valor entero.
   * @param min mínimo, o nulo
   * @param max máximo, o nulo */
  public record Range(Long min, Long max) {
    /** @param value valor a comprobar
     * @return si está dentro de los límites */
    public boolean contains(long value) {
      return (min == null || value >= min) && (max == null || value <= max);
    }
  }

  /** Rechaza claves ajenas y un default fuera de rango. */
  public DeclaredParameter {
    Objects.requireNonNull(type, "type");
    Objects.requireNonNull(valueType, "valueType");
    Objects.requireNonNull(readiness, "readiness");
    Objects.requireNonNull(defaultValue, "defaultValue");
    range = range == null ? new Range(null, null) : range;
    if (key == null || !key.startsWith(PREFIX)) {
      throw new IllegalArgumentException("La clave debe empezar con t07.");
    }
    if (valueType == ValueType.INTEGER) {
      if (!(defaultValue instanceof Number number)) {
        throw new IllegalArgumentException("El default debe ser numérico");
      }
      if (!range.contains(number.longValue())) {
        throw new IllegalArgumentException("El default está fuera de rango");
      }
    }
  }
}
