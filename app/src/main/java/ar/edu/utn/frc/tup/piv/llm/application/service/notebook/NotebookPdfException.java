package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import java.io.Serial;

/** Por qué no se pudo generar un PDF del cuaderno: el código es un motivo de
 * {@link ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFailure}, que lo
 * traduce para el alumno. */
public class NotebookPdfException extends RuntimeException {
  @Serial
  private static final long serialVersionUID = 1L;
  /** Motivo interno. */
  private final String failureCode;

  /** @param codeParam motivo interno */
  public NotebookPdfException(String codeParam) {
    super(codeParam);
    this.failureCode = codeParam;
  }

  /** @return motivo interno */
  public String code() {
    return failureCode;
  }
}
