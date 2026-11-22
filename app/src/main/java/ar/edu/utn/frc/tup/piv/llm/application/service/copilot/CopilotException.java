package ar.edu.utn.frc.tup.piv.llm.application.service.copilot;

import java.util.List;

/**
 * Falla de un caso de uso del copiloto que el controller traduce a RFC 7807.
 * Lleva el código del contrato v1 y, si
 * corresponde, los motivos por campo ({@link Violation}) y la revisión vigente.
 * El texto del mensaje es interno: el
 * handler nunca lo muestra al docente.
 */
public abstract class CopilotException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Código del contrato, por ejemplo {@code COPILOT_SESSION_NOT_FOUND}. */
  private final String codeValue;
  /** Motivos por campo; vacío si no aplica. */
  private final List<Violation> violations;
  /** Revisión vigente, solo con {@code COPILOT_REVISION_CONFLICT}; si no, nulo.
   */
  private final Long revisionValue;

  /**
   * @param codeParam código del contrato
   * @param message texto interno
   * @param errorsParam motivos por campo
   * @param currentRevisionParam revisión vigente, o nulo
   */
  protected CopilotException(String codeParam, String message, List<Violation> errorsParam,
      Long currentRevisionParam) {
    super(message);
    this.codeValue = codeParam;
    this.violations = List.copyOf(errorsParam);
    this.revisionValue = currentRevisionParam;
  }

  /** @return código del contrato */
  public String code() {
    return codeValue;
  }

  /** @return motivos por campo, vacío si no hay */
  public List<Violation> errors() {
    return violations;
  }

  /** @return revisión vigente si el código es un conflicto de revisión, o nulo
   */
  public Long currentRevision() {
    return revisionValue;
  }

  /**
   * Motivo de rechazo de un campo.
   *
   * @param path ruta del campo, por ejemplo {@code text} o {@code patch[0].op}
   * @param code motivo corto, por ejemplo {@code REQUIRED}
   */
  public record Violation(String path, String code) {
  }

  /** Sesión o turno inexistente, o de otro docente u otro curso. */
  public static final class NotFound extends CopilotException {

    private static final long serialVersionUID = 1L;

    /**
     * @param codeParam {@code COPILOT_SESSION_NOT_FOUND} o {@code
     * COPILOT_TURN_NOT_FOUND}
     * @param message texto interno
     */
    public NotFound(String codeParam, String message) {
      super(codeParam, message, List.of(), null);
    }
  }

  /** La sesión venció: no admite cambios. */
  public static final class Expired extends CopilotException {

    private static final long serialVersionUID = 1L;

    /** @param message texto interno */
    public Expired(String message) {
      super("COPILOT_SESSION_EXPIRED", message, List.of(), null);
    }
  }

  /** El pedido no cumple la forma o las reglas del recurso. */
  public static final class Validation extends CopilotException {

    private static final long serialVersionUID = 1L;

    /**
     * @param message texto interno
     * @param errorsParam motivos por campo
     */
    public Validation(String message, List<Violation> errorsParam) {
      super("COPILOT_VALIDATION", message, errorsParam, null);
    }

    /**
     * @param message texto interno
     * @param path campo rechazado
     * @param code motivo corto
     */
    public Validation(String message, String path, String code) {
      this(message, List.of(new Violation(path, code)));
    }

    /**
     * @param message texto interno
     * @param path campo rechazado
     * @param code motivo corto
     * @param cause falla original
     */
    public Validation(String message, String path, String code, Throwable cause) {
      this(message, path, code);
      initCause(cause);
    }
  }

  /** Estado que impide la operación: revisión vieja, turno en curso, etapa
   * incompleta, sesión ya entregada o entrega de desafío no disponible. */
  public static final class Conflict extends CopilotException {

    private static final long serialVersionUID = 1L;

    /**
     * @param codeParam código del contrato
     * @param message texto interno
     * @param currentRevisionParam revisión vigente, solo para la revisión
     * vieja; si no, nulo
     */
    public Conflict(String codeParam, String message, Long currentRevisionParam) {
      super(codeParam, message, List.of(), currentRevisionParam);
    }

    /**
     * @param codeParam código del contrato
     * @param message texto interno
     */
    public Conflict(String codeParam, String message) {
      this(codeParam, message, (Long) null);
    }

    /**
     * @param codeParam código del contrato
     * @param message texto interno
     * @param errorsParam motivos por campo, por ejemplo los ítems del
     * checklist que faltan
     */
    public Conflict(String codeParam, String message, List<Violation> errorsParam) {
      super(codeParam, message, errorsParam, null);
    }
  }

  /** La sesión agotó sus mensajes con modelo. */
  public static final class TurnLimit extends CopilotException {

    private static final long serialVersionUID = 1L;

    /** @param message texto interno */
    public TurnLimit(String message) {
      super("COPILOT_TURN_LIMIT_REACHED", message, List.of(), null);
    }
  }
}
