package ar.edu.utn.frc.tup.piv.llm.domain.ai;

/** Vector denso crudo del {@link EmbeddingPort}, antes de validar su dimensión.
 * @param vector vector denso; puede estar vacío si no se pudo vectorizar ese texto
 * @param provider proveedor que generó el vector
 * @param model modelo de embeddings usado */
public record EmbeddingResult(float[] vector, String provider, String model) { }
