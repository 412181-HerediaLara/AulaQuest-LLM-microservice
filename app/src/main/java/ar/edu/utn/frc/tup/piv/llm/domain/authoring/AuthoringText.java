package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

/** Reglas de texto comunes a lo que el docente carga en el asistente. */
final class AuthoringText {

  private AuthoringText() {
  }

  /** @param value texto obligatorio
   * @param field nombre del campo para el mensaje
   * @param max largo máximo */
  static void require(String value, String field, int max) {
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException(field + " is required");
    }
    optional(value, field, max);
  }

  /** @param value texto opcional
   * @param field nombre del campo para el mensaje
   * @param max largo máximo */
  static void optional(String value, String field, int max) {
    if (value != null && value.length() > max) {
      throw new IllegalArgumentException(field + " must have at most " + max + " characters");
    }
  }
}
