package ar.edu.utn.frc.tup.piv.llm.application.inference;

/** Pedido de inferencia rechazado sin guardar estado: se puede reintentar con
 * el mismo id. El código es el {@code error} estable del contrato. */
public class InferenceRejectedException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** Código estable del rechazo. */
  private final Reason rejection;

  /** @param reasonParam por qué se rechazó */
  public InferenceRejectedException(Reason reasonParam) {
    super(reasonParam.code());
    this.rejection = reasonParam;
  }

  /** @return por qué se rechazó */
  public Reason reason() {
    return rejection;
  }

  /** Motivos de rechazo sin estado. */
  public enum Reason {
    /** Flag del evaluador ausente o en false (409). */
    EVALUATOR_DISABLED("evaluator_disabled"),
    /** Cursos no respondió el modo del curso (503). */
    COURSE_MODE_UNAVAILABLE("course_mode_unavailable"),
    /** Presupuesto agotado al aceptar. */
    BUDGET_EXHAUSTED("budget_exhausted"),
    /** El curso no tiene modelo habilitado para el evaluador (503). */
    MODEL_UNAVAILABLE("model_unavailable");

    /** Código estable del contrato. */
    private final String wire;

    Reason(String wireParam) {
      this.wire = wireParam;
    }

    /** @return código estable del contrato */
    public String code() {
      return wire;
    }
  }
}
