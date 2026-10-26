package ar.edu.utn.frc.tup.piv.llm.domain.parameter;

import java.util.Objects;

/** @param key clave, siempre con prefijo {@code t07.}
 * @param label nombre y descripción en español, los que ve el ADMIN
 * @param type quién puede fijarlo
 * @param valueType tipo del valor
 * @param limits valor de fábrica y límites permitidos
 * @param readiness si el código ya lee el valor publicado */
public record DeclaredParameter(String key, Label label, Type type,
    ValueType valueType, Limits limits, Readiness readiness) {

  /** Prefijo exclusivo de Tema 07. */
  public static final String PREFIX = "t07.";
  /** Largo máximo de una clave (límite de la base de Backoffice). */
  public static final int MAX_KEY = 50;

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

  /** Textos que ve el ADMIN, en español.
   * @param name nombre legible, hasta 100 caracteres
   * @param description qué controla, hasta 500 caracteres */
  public record Label(String name, String description) {
    /** Largo máximo del nombre. */
    private static final int MAX_NAME = 100;
    /** Largo máximo de la descripción. */
    private static final int MAX_DESCRIPTION = 500;

    /** Rechaza un nombre vacío o textos más largos que el contrato. */
    public Label {
      if (name == null || name.isBlank() || name.length() > MAX_NAME) {
        throw new IllegalArgumentException("El nombre es obligatorio (100)");
      }
      if (description != null && description.length() > MAX_DESCRIPTION) {
        throw new IllegalArgumentException("La descripción excede 500");
      }
    }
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

  /** El mismo valor que usa el código si nadie publica otro, y su rango.
   * @param defaultValue valor de fábrica
   * @param range límites permitidos */
  public record Limits(Object defaultValue, Range range) {
    /** Lo que rige cuando no se declara rango. */
    private static final Range UNBOUNDED = new Range(null, null);

    /** El valor de fábrica es obligatorio. */
    public Limits {
      Objects.requireNonNull(defaultValue, "defaultValue");
    }

    /** @return el rango declarado, o sin límites si no hay */
    @Override
    public Range range() {
      return range == null ? UNBOUNDED : range;
    }
  }

  /** Rechaza claves ajenas y un default fuera de rango. */
  public DeclaredParameter {
    Objects.requireNonNull(label, "label");
    Objects.requireNonNull(type, "type");
    Objects.requireNonNull(valueType, "valueType");
    Objects.requireNonNull(limits, "limits");
    Objects.requireNonNull(readiness, "readiness");
    if (key == null || !key.startsWith(PREFIX)) {
      throw new IllegalArgumentException("La clave debe empezar con t07.");
    }
    if (key.length() > MAX_KEY) {
      throw new IllegalArgumentException("La clave excede 50 caracteres");
    }
    if (valueType == ValueType.INTEGER) {
      if (!(limits.defaultValue() instanceof Number number)) {
        throw new IllegalArgumentException("El default debe ser numérico");
      }
      if (!limits.range().contains(number.longValue())) {
        throw new IllegalArgumentException("El default está fuera de rango");
      }
    }
  }

  /** @return el valor de fábrica */
  public Object defaultValue() {
    return limits.defaultValue();
  }

  /** @return los límites permitidos */
  public Range range() {
    return limits.range();
  }
}
