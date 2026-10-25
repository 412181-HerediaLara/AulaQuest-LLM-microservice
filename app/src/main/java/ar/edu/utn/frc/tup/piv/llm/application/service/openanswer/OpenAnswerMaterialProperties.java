package ar.edu.utn.frc.tup.piv.llm.application.service.openanswer;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

// Búsqueda del material por enunciado (llm.open-answer.material.*), para las
// preguntas sin origin. `//` y no Javadoc, como OpenAnswerAiProperties.
// - topK: cuántos fragmentos se toman como máximo.
// - vectorMinScore: piso de similitud de la búsqueda vectorial; por defecto,
//   el mismo que usa el RAG para el chat (llm.rag.min-score-threshold).
// - lexicalMinScore: piso del score léxico normalizado (0 a 1). Como la
//   búsqueda léxica exige todas las palabras, cualquier coincidencia sirve.
// - embeddingTimeout: espera máxima para vectorizar el enunciado.
@ConfigurationProperties(prefix = "llm.open-answer.material")
public record OpenAnswerMaterialProperties(
    int topK,
    double vectorMinScore,
    double lexicalMinScore,
    Duration embeddingTimeout,
    Boolean statementTermsFirst) {

  /** Mínimo de fragmentos que tiene sentido pedir. */
  private static final int MIN_TOP_K = 1;

  /** Exige valores que tengan sentido: si no, el servicio no arranca. */
  public OpenAnswerMaterialProperties {
    if (topK < MIN_TOP_K) {
      throw new IllegalArgumentException("llm.open-answer.material.top-k tiene que ser al menos 1");
    }
    if (!inUnitRange(vectorMinScore) || !inUnitRange(lexicalMinScore)) {
      throw new IllegalArgumentException(
          "llm.open-answer.material.*-min-score tiene que estar entre 0 y 1");
    }
    if (embeddingTimeout == null || embeddingTimeout.isNegative() || embeddingTimeout.isZero()) {
      throw new IllegalArgumentException(
          "llm.open-answer.material.embedding-timeout tiene que ser positivo");
    }
  }

  private static boolean inUnitRange(double value) {
    return !Double.isNaN(value) && value >= 0 && value <= 1;
  }
}
