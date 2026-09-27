package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** La búsqueda vectorial (RAG) no está disponible en esta instancia: la base no
 * tiene pgvector o RAG se deshabilitó por configuración. Se traduce a 503. */
public final class RagUnavailableException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** @param reason motivo legible por el que RAG está deshabilitado */
  public RagUnavailableException(String reason) {
    super(reason);
  }
}
