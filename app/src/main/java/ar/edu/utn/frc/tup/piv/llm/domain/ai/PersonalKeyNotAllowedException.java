package ar.edu.utn.frc.tup.piv.llm.domain.ai;

/** Una llamada iba a salir con la key personal de un docente sin que esté
 * activada para ella ({@link PersonalKeyUse}). El Gateway la frena antes de
 * llamar al proveedor. */
public class PersonalKeyNotAllowedException extends IllegalStateException {
  private static final long serialVersionUID = 1L;

  /** @param function función de la llamada */
  public PersonalKeyNotAllowedException(ModelFunction function) {
    super("La key personal de un docente no se usa para " + function.name().toLowerCase(java.util.Locale.ROOT)
        + ": esa llamada sale con la key del sistema");
  }
}
