package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/**
 * El material publicado no cumple una regla del contrato de ingesta por
 * referencia (HU #3964 / T19).
 */
public class MaterialRejectionException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** Código canónico del contrato (sin datos dinámicos). */
  private final String failureCode;
  /** Sub-código granular opcional para diagnóstico docente. */
  private final String subReasonCode;
  /** Mensaje opcional en lenguaje natural para el docente. */
  private final String humanHintMessage;

  /**
   * @param codeValue código canónico del contrato
   * @param reason motivo legible, sin contenido del material
   */
  public MaterialRejectionException(String codeValue, String reason) {
    this(codeValue, null, null, reason);
  }

  /**
   * @param codeValue código canónico del contrato
   * @param subReasonParam sub-código granular de diagnóstico
   * @param humanHintParam sugerencia en lenguaje natural
   * @param reason motivo legible
   */
  public MaterialRejectionException(
      String codeValue, String subReasonParam, String humanHintParam, String reason) {
    super(reason);
    this.failureCode = codeValue;
    this.subReasonCode = subReasonParam;
    this.humanHintMessage = humanHintParam;
  }

  /** @return el código canónico del contrato */
  public String code() {
    return failureCode;
  }

  /** @return el sub-código granular de diagnóstico, o {@code null} */
  public String subReason() {
    return subReasonCode;
  }

  /** @return la pista o sugerencia para el docente, o {@code null} */
  public String humanHint() {
    return humanHintMessage;
  }
}
