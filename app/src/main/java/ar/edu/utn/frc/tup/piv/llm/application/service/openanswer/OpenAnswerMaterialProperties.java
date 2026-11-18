package ar.edu.utn.frc.tup.piv.llm.application.service.openanswer;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

// Búsqueda del material por enunciado (llm.open-answer.material.*), para las
// preguntas sin origin. `//` y no Javadoc, como OpenAnswerAiProperties.
// - topK: cuántos fragmentos se toman como máximo.
// - vectorMinScore: piso de similitud de la búsqueda vectorial; por defecto,
//   el mismo que usa el RAG para el chat (llm.rag.min-score-threshold).
// - lexicalMinScore: piso del score léxico normalizado (0 a 1). Queda en 0
//   también con lexicalAnyTerm: medido en el paso 6, ningún piso entre 0,05 y
//   0,2 saca ruido y 0,3 ya pierde material correcto.
// - embeddingTimeout: espera máxima para vectorizar el enunciado.
// - lexicalAnyTerm: la búsqueda léxica acepta fragmentos con cualquier término
//   del enunciado y ordena por coincidencia, en lugar de exigirlos todos
//   (paso 6 del plan léxico). Sin valor, encendido.
// - lexicalWithoutStopwords: la búsqueda léxica no usa las palabras vacías del
//   enunciado ("qué hace", "cuáles son"), que traían material de otro tema
//   (registro 2026-11-14). Sin valor, encendido.
// - withoutRepeatedLines: el material llega sin las líneas que se repiten en
//   muchos fragmentos de su documento, como encabezados y pies de página
//   (registro 2026-11-14). Sin valor, encendido.
@ConfigurationProperties(prefix = "llm.open-answer.material")
public record OpenAnswerMaterialProperties(
    int topK,
    double vectorMinScore,
    double lexicalMinScore,
    Duration embeddingTimeout,
    Boolean statementTermsFirst,
    Boolean lexicalAnyTerm,
    Boolean lexicalWithoutStopwords,
    Boolean withoutRepeatedLines) {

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

  /** @return si la búsqueda léxica acepta cualquier término del enunciado */
  public boolean anyTermLexicalSearch() {
    return !Boolean.FALSE.equals(lexicalAnyTerm);
  }

  /** @return si la búsqueda léxica deja afuera las palabras vacías del enunciado */
  public boolean lexicalSearchWithoutStopwords() {
    return !Boolean.FALSE.equals(lexicalWithoutStopwords);
  }

  /** @return si el material llega sin las líneas repetidas de su documento */
  public boolean stripRepeatedLines() {
    return !Boolean.FALSE.equals(withoutRepeatedLines);
  }

  private static boolean inUnitRange(double value) {
    return !Double.isNaN(value) && value >= 0 && value <= 1;
  }
}
