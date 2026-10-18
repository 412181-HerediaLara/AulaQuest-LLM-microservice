package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** Único criterio de "conviene reintentar por el status HTTP de una descarga
 * externa": sin respuesta (0, fallo de red), límite de solicitudes (429) o
 * servidor (5xx). Un 4xx distinto es del cliente y no se arregla reintentando.
 * Centraliza la regla que antes estaba copiada en el cliente innertube, el
 * adaptador de transcripción y el clasificador de ingesta. */
public final class TransientHttpStatus {

  /** Status de límite de solicitudes. */
  private static final int TOO_MANY_REQUESTS = 429;

  /** Primer status de la familia 5xx. */
  private static final int SERVER_ERROR = 500;

  private TransientHttpStatus() {
    // Clase de reglas: no instanciable.
  }

  /** @param status status HTTP observado, o {@code 0} si no hubo respuesta
   * @return {@code true} si conviene reintentar */
  public static boolean isTransient(int status) {
    return status == 0 || status == TOO_MANY_REQUESTS || status >= SERVER_ERROR;
  }
}
