package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases;

/**
 * Pedido de casos o de ensayo rechazado antes de encolar.
 * Lleva el código del contrato para que el controller lo traduzca a RFC 7807.
 */
public class CopilotCaseException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Código del contrato. */
  private final String codeValue;
  /** Revisión vigente, solo con {@code COPILOT_REVISION_CONFLICT}; si no, nulo. */
  private final Long revisionValue;

  /**
   * @param codeParam código del contrato
   * @param message texto interno (no se muestra al docente)
   */
  public CopilotCaseException(String codeParam, String message) {
    this(codeParam, message, null);
  }

  /**
   * @param codeParam código del contrato
   * @param message texto interno
   * @param currentRevisionParam revisión vigente, o nulo
   */
  public CopilotCaseException(String codeParam, String message, Long currentRevisionParam) {
    super(message);
    this.codeValue = codeParam;
    this.revisionValue = currentRevisionParam;
  }

  /** @return código del contrato */
  public String code() {
    return codeValue;
  }

  /** @return revisión vigente si el código es un conflicto de revisión, o nulo */
  public Long currentRevision() {
    return revisionValue;
  }
}
