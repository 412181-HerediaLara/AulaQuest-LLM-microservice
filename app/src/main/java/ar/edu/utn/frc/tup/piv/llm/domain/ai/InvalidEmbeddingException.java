package ar.edu.utn.frc.tup.piv.llm.domain.ai;

/** El adaptador de embeddings devolvió un vector nulo o de dimensión inesperada
 * — nunca se propaga como si fuera válido, mismo criterio que {@link
 * InvalidModelResponseException}. */
public class InvalidEmbeddingException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** @param message detalle de por qué el vector es inválido */
  public InvalidEmbeddingException(String message) {
    super(message);
  }
}
