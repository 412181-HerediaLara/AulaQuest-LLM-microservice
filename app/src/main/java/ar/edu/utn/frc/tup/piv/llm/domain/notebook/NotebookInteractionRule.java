package ar.edu.utn.frc.tup.piv.llm.domain.notebook;

import java.util.Objects;

/** Cuántas interacciones puede hacer un alumno en el cuaderno por período.
 * @param limit interacciones por período
 * @param period cada cuánto se restablece */
public record NotebookInteractionRule(int limit, InteractionPeriod period) {
  /** Exige un límite positivo y un período. */
  public NotebookInteractionRule {
    if (limit <= 0) {
      throw new IllegalArgumentException("El límite de interacciones es positivo");
    }
    Objects.requireNonNull(period, "period");
  }

  /** @param stored lo que fijó el docente; un campo en {@code null} usa el de acá
   * @return la regla que rige */
  public NotebookInteractionRule overriddenBy(Overrides stored) {
    if (stored == null) {
      return this;
    }
    return new NotebookInteractionRule(stored.limit() == null ? limit : stored.limit(),
        stored.period() == null ? period : stored.period());
  }

  /** Lo que fija el docente; cada campo en {@code null} deja el default.
   * @param limit interacciones por período
   * @param period cada cuánto se restablece */
  public record Overrides(Integer limit, InteractionPeriod period) {
    /** Sin nada fijado. */
    public static final Overrides NONE = new Overrides(null, null);

    /** Exige un límite positivo cuando se fija. */
    public Overrides {
      if (limit != null && limit <= 0) {
        throw new IllegalArgumentException("El límite de interacciones es positivo");
      }
    }
  }
}
