package ar.edu.utn.frc.tup.piv.llm.domain.generator;

/**
 * Falló la key personal que el docente activó para el generador en el curso
 * (decisión del 2026-10-21). No se cae a la key del sistema: el docente ve el
 * error explicado y decide si arregla su key o la desactiva en el curso.
 */
public final class PersonalKeyFailureException extends IllegalStateException {

  private static final long serialVersionUID = 1L;

  /** Lo que ve el docente, sin detalles del proveedor ni de la key. */
  public static final String DETAIL =
      "Falló tu key personal: revisala en tu perfil o desactivala en la IA de este curso";

  /** @param cause falla original del AI Gateway */
  public PersonalKeyFailureException(Throwable cause) {
    super(DETAIL, cause);
  }
}
