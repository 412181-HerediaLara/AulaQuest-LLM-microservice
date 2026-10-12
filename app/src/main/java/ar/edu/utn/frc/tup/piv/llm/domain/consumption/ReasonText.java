package ar.edu.utn.frc.tup.piv.llm.domain.consumption;

/** Motivo de un movimiento de dinero: texto libre de hasta 500 caracteres. */
public final class ReasonText {
  /** Nombre del campo en el cable. */
  private static final String FIELD = "reason";
  /** Largo maximo del motivo, el de la columna. */
  private static final int MAX_LENGTH = 500;

  private ReasonText() {
    // Clase utilitaria.
  }

  /** @param reason motivo recibido
   * @return el motivo sin espacios en los extremos
   * @throws InvalidConsumptionParameterException si falta o es muy largo */
  public static String required(String reason) {
    if (reason == null || reason.isBlank()) {
      throw new InvalidConsumptionParameterException(FIELD, "reason es obligatorio");
    }
    return optional(reason);
  }

  /** @param reason motivo recibido, o nulo
   * @return el motivo sin espacios en los extremos, o {@code null} si no hay
   * @throws InvalidConsumptionParameterException si es muy largo */
  public static String optional(String reason) {
    if (reason == null || reason.isBlank()) {
      return null;
    }
    String trimmed = reason.trim();
    if (trimmed.length() > MAX_LENGTH) {
      throw new InvalidConsumptionParameterException(
          FIELD, "reason admite como maximo " + MAX_LENGTH + " caracteres");
    }
    return trimmed;
  }
}
