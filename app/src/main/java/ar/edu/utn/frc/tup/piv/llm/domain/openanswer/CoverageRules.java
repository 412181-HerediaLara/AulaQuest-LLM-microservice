package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

// Lo que suma el paso 5 (registro 2026-11-08) a la cobertura. Con NONE es
// la de siempre: todos los términos pesan igual y no se mira la negación.
// - negation: un término cuenta solo si la respuesta lo usa como la
//   referencia; referencePolarity dice cómo lo usa ella (afirmado o negado).
// - weights: peso de cada término; uno que no está pesa 1.
// - statementTerms: términos del enunciado que cuentan solo si la respuesta
//   cubre también otro término (registro 2026-11-16).
// - alternatives: sinónimos del docente de cada término (registro 2026-11-19);
//   el término cuenta si aparece él o cualquiera de ellos.
/** @param negation si se mira la negación
 * @param referencePolarity cómo usa cada término la referencia
 * @param weights peso de cada término clave; vacío, todos iguales
 * @param statementTerms términos que cuentan solo junto a otro
 * @param alternatives sinónimos de cada término; vacío, ninguno */
public record CoverageRules(boolean negation, Negation.Polarity referencePolarity,
    Map<String, Double> weights, Set<String> statementTerms,
    Map<String, List<String>> alternatives) {

  /** La cobertura anterior al paso 5. */
  public static final CoverageRules NONE =
      new CoverageRules(false, Negation.Polarity.NONE, Map.of());

  /** Exige la polaridad y copia los pesos, el enunciado y los sinónimos. */
  public CoverageRules {
    Objects.requireNonNull(referencePolarity, "referencePolarity");
    weights = Map.copyOf(weights);
    statementTerms = Set.copyOf(statementTerms);
    alternatives = Map.copyOf(alternatives);
  }

  /** Sin sinónimos, como antes del 2026-11-19.
   * @param withNegation si se mira la negación
   * @param polarity cómo usa cada término la referencia
   * @param termWeights peso de cada término clave; vacío, todos iguales
   * @param conditional términos que cuentan solo junto a otro */
  public CoverageRules(boolean withNegation, Negation.Polarity polarity,
      Map<String, Double> termWeights, Set<String> conditional) {
    this(withNegation, polarity, termWeights, conditional, Map.of());
  }

  /** Sin términos condicionales, como antes del 2026-11-16.
   * @param withNegation si se mira la negación
   * @param polarity cómo usa cada término la referencia
   * @param termWeights peso de cada término clave; vacío, todos iguales */
  public CoverageRules(boolean withNegation, Negation.Polarity polarity,
      Map<String, Double> termWeights) {
    this(withNegation, polarity, termWeights, Set.of());
  }

  /** @param terms términos del enunciado ({@link KeyTerms#statementTermsOf})
   * @return las mismas reglas con esos términos condicionales */
  public CoverageRules withStatementTerms(Set<String> terms) {
    return new CoverageRules(negation, referencePolarity, weights, terms, alternatives);
  }

  /** @param synonyms sinónimos de cada término clave
   * @return las mismas reglas con esos sinónimos */
  public CoverageRules withAlternatives(Map<String, List<String>> synonyms) {
    return new CoverageRules(negation, referencePolarity, weights, statementTerms, synonyms);
  }

  /** @param term término clave
   * @return sus sinónimos; vacío si no tiene */
  public List<String> alternativesOf(String term) {
    return alternatives.getOrDefault(term, List.of());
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
