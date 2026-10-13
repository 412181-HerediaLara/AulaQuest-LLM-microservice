package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import java.util.List;

/** El pedido incumple reglas; lista todas las violaciones encontradas. */
public final class InvalidGenerationRequestException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Violaciones encontradas, una por regla incumplida. */
  private final transient List<String> violationList;

  /** @param violations reglas incumplidas, al menos una */
  public InvalidGenerationRequestException(List<String> violations) {
    super(String.join("; ", violations));
    this.violationList = List.copyOf(violations);
  }

  /** @return reglas incumplidas */
  public List<String> violations() {
    return violationList;
  }
}
