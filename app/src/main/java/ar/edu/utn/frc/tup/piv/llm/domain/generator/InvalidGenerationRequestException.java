package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import java.util.List;

/** El pedido incumple reglas; lista todas las violaciones encontradas. */
public final class InvalidGenerationRequestException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Violaciones encontradas, una por regla incumplida. */
  private final transient List<String> violationList;

  /** Violaciones estructuradas equivalentes, para el {@code errors[]} del contrato. */
  private final transient List<GenerationViolation> detailList;

  /** @param violations reglas incumplidas, al menos una */
  public InvalidGenerationRequestException(List<String> violations) {
    this(violations, List.of());
  }

  /** @param violations reglas incumplidas en texto, al menos una
   * @param details reglas incumplidas estructuradas, alineadas por índice */
  public InvalidGenerationRequestException(
      List<String> violations, List<GenerationViolation> details) {
    super(String.join("; ", violations));
    this.violationList = List.copyOf(violations);
    this.detailList = List.copyOf(details);
  }

  /** @return reglas incumplidas en texto */
  public List<String> violations() {
    return violationList;
  }

  /** @return reglas incumplidas estructuradas */
  public List<GenerationViolation> details() {
    return detailList;
  }
}
