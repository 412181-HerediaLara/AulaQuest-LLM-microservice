package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

/** El asistente de rúbricas no está disponible porque el camino con IA del
 * corrector está apagado en la plataforma. No es culpa del curso: el 409 no
 * debe decir que el curso no usa IA. */
public class RubricAssistantDisabledException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Crea la falla con un motivo fijo, sin datos del curso ni del docente. */
  public RubricAssistantDisabledException() {
    super("El camino con IA del corrector está apagado");
  }
}
