package ar.edu.utn.frc.tup.piv.llm.moderation.application;

/** Sanea valores que vienen del cliente antes de escribirlos en un log, para
 * que no puedan falsear líneas (CR/LF y otros caracteres de control). */
public final class LogSafe {

  /** Largo máximo de un valor logueado. */
  private static final int MAX_LENGTH = 100;

  private LogSafe() { }

  /** @param value valor recibido del cliente (puede ser {@code null})
   * @return el valor sin caracteres de control y con largo acotado */
  public static String value(String value) {
    if (value == null) {
      return "";
    }
    String clean = value.replaceAll("\\p{Cntrl}", "_");
    return clean.length() > MAX_LENGTH ? clean.substring(0, MAX_LENGTH) : clean;
  }
}
