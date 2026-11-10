package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

// Lo que suma el paso 5 (registro 2026-11-08) a la cobertura. Con NONE es
// la de siempre: todos los términos pesan igual y no se mira la negación.
// - negation: un término cuenta solo si la respuesta lo usa como la
//   referencia; referencePolarity dice cómo lo usa ella (afirmado o negado).
// - weights: peso de cada término; uno que no está pesa 1.
/** @param negation si se mira la negación
 * @param referencePolarity cómo usa cada término la referencia
 * @param weights peso de cada término clave; vacío, todos iguales */
public record CoverageRules(
    boolean negation, Negation.Polarity referencePolarity, Map<String, Double> weights) {

  /** La cobertura anterior al paso 5. */
  public static final CoverageRules NONE =
      new CoverageRules(false, Negation.Polarity.NONE, Map.of());

  /** Exige la polaridad y copia los pesos. */
  public CoverageRules {
    Objects.requireNonNull(referencePolarity, "referencePolarity");
    weights = Map.copyOf(weights);
  }

  // La referencia de la polaridad es la respuesta modelo; sin ella, el
  // material: de ahí salen los términos clave. El peso solo corre con
  // respuesta modelo: sin ella los términos son los más repetidos del
  // material y la frecuencia inversa les daba el peso más bajo.
  /** @param negation si se mira la negación @param weighted si pesan por rareza
   * @param referenceAnswer respuesta modelo, posiblemente null
   * @param fragments textos del material @param keyTerms términos clave
   * @param analyzer cómo se sacaron los términos clave
   * @return las reglas para {@link CoverageCorrector} */
  public static CoverageRules of(boolean negation, boolean weighted, String referenceAnswer,
      List<String> fragments, List<String> keyTerms, TermAnalyzer analyzer) {
    Negation.Polarity polarity = Negation.Polarity.NONE;
    if (negation) {
      polarity = referenceAnswer == null
          ? Negation.of(fragments, analyzer) : Negation.of(referenceAnswer, analyzer);
    }
    Map<String, Double> weights = Map.of();
    if (weighted && referenceAnswer != null) {
      List<String> texts = new ArrayList<>(fragments);
      texts.add(0, referenceAnswer);
      weights = TermWeights.inverseFrequency(texts, keyTerms, analyzer);
    }
    return new CoverageRules(negation, polarity, weights);
  }

  /** @param term término clave
   * @return su peso; 1 si no tiene */
  public double weightOf(String term) {
    return weights.getOrDefault(term, 1.0);
  }
}
