package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** El material publicado no cumple una regla del contrato de ingesta por
 * referencia (HU #3964 / T19): tipo no soportado, tamaño excedido o archivo
 * inválido. Es un fallo permanente: llevar el código estable al reporte es
 * responsabilidad del clasificador de fallos; reintentar devuelve lo mismo. */
public class MaterialRejectionException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** Código canónico del contrato ({@code failureReason}), sin datos dinámicos. */
  private final String failureCode;

  /** @param codeValue código canónico del contrato
   * @param reason motivo legible, sin contenido del material */
  public MaterialRejectionException(String codeValue, String reason) {
    super(reason);
    this.failureCode = codeValue;
  }

  /** @return el código canónico del contrato */
  public String getCode() {
    return failureCode;
  }
}
