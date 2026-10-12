package ar.edu.utn.frc.tup.piv.llm.domain.consumption;

import java.util.Locale;

/** Rol por el que se filtra la vista de consumo por usuario. */
public enum ConsumptionRole {
  /** Profesores: usan el generador y no reciben dinero asignado. */
  PROFESSOR,
  /** Alumnos: reciben dinero asignado y usan el tutor, el agente y el evaluador. */
  STUDENT;

  /** Nombre del parametro en el cable. */
  private static final String PARAMETER = "role";

  /** @param text valor de la consulta, {@code PROFESSOR} o {@code STUDENT}
   * @return el rol
   * @throws InvalidConsumptionParameterException si falta o no es valido */
  public static ConsumptionRole parse(String text) {
    if (text == null || text.isBlank()) {
      throw new InvalidConsumptionParameterException(
          PARAMETER, "role es obligatorio: PROFESSOR o STUDENT");
    }
    try {
      return valueOf(text.trim().toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException exception) {
      throw new InvalidConsumptionParameterException(
          PARAMETER, "role debe ser PROFESSOR o STUDENT", exception);
    }
  }
}
