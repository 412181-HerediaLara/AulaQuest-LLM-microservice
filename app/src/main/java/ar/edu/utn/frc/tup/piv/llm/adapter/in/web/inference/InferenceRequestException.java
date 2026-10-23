package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.inference;

import org.springframework.http.HttpStatus;

/** Pedido de inferencia inválido o recurso inexistente, con el {@code error}
 * estable del contrato. El mensaje nunca lleva contenido del pedido. */
public class InferenceRequestException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** Estado HTTP de la respuesta. */
  private final HttpStatus httpStatus;
  /** Código estable del contrato. */
  private final String errorCode;

  /** @param statusParam estado HTTP
   * @param codeParam código estable del contrato
   * @param detail detalle sin contenido del pedido */
  public InferenceRequestException(HttpStatus statusParam, String codeParam, String detail) {
    this(statusParam, codeParam, detail, null);
  }

  /** @param statusParam estado HTTP
   * @param codeParam código estable del contrato
   * @param detail detalle sin contenido del pedido
   * @param cause causa, o {@code null} */
  public InferenceRequestException(HttpStatus statusParam, String codeParam, String detail, Throwable cause) {
    super(detail, cause);
    this.httpStatus = statusParam;
    this.errorCode = codeParam;
  }

  /** @param detail qué campo no cumple
   * @return 400 validation_error */
  static InferenceRequestException invalid(String detail) {
    return invalid(detail, null);
  }

  /** @param detail qué campo no cumple
   * @param cause causa de la lectura fallida
   * @return 400 validation_error */
  static InferenceRequestException invalid(String detail, Throwable cause) {
    return new InferenceRequestException(HttpStatus.BAD_REQUEST, "validation_error", detail, cause);
  }

  /** @return estado HTTP */
  public HttpStatus status() {
    return httpStatus;
  }

  /** @return código estable del contrato */
  public String code() {
    return errorCode;
  }
}
