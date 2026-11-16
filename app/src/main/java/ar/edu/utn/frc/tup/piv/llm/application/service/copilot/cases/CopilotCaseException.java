package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases;

/**
 * Pedido de casos o de ensayo rechazado antes de encolar. Lleva el código del contrato
 * ({@code COPILOT_VALIDATION}, {@code COPILOT_REVISION_CONFLICT}, {@code COPILOT_TURN_IN_PROGRESS},
 * {@code COPILOT_SESSION_NOT_FOUND} o {@code COPILOT_SESSION_EXPIRED}) para que el controller lo traduzca a RFC 7807.
 */
public class CopilotCaseException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Código del contrato. */
  private final String code;
  /** Revisión vigente, solo con {@code COPILOT_REVISION_CONFLICT}; si no, nulo. */
  private final Long currentRevision;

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
    this.code = codeParam;
    this.currentRevision = currentRevisionParam;
  }

  /** @return código del contrato */
  public String code() {
    return code;
  }

  /** @return revisión vigente si el código es un conflicto de revisión, o nulo */
  public Long currentRevision() {
    return currentRevision;
  }
}
