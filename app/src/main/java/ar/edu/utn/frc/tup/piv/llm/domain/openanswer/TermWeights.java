package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

// Peso de cada término clave por su rareza (registro 2026-11-08, paso 5): la
// frecuencia inversa entre las oraciones de la respuesta modelo y del
// material. Un término de casi todas las oraciones ("sistema", "datos") pesa
// menos que uno de una sola ("idempotencia").
/** Calcula el peso de los términos clave de una pregunta. */
public final class TermWeights {

  /** Fin de oración: cada una cuenta como un documento. */
  private static final Pattern SENTENCES = Pattern.compile("[.;:!?¡¿]+");

  private TermWeights() { }

  /** {@code ln(1 + oraciones / oraciones con el término)}; un término que no
   * está en ninguna oración pesa como si estuviera en una.
   * @param texts respuesta modelo y material; los null se saltean
   * @param keyTerms términos clave
   * @param analyzer idioma y raíz con que se sacaron los términos
   * @return el peso de cada término clave, siempre mayor que 0 */
  public static Map<String, Double> inverseFrequency(
      List<String> texts, List<String> keyTerms, TermAnalyzer analyzer) {
    List<Set<String>> sentences = new ArrayList<>();
    for (String text : texts) {
      if (text != null) {
        for (String sentence : SENTENCES.split(text)) {
          Set<String> terms = Set.copyOf(analyzer.contentWords(sentence));
          if (!terms.isEmpty()) {
            sentences.add(terms);
          }
        }
      }
    }
    Map<String, Double> weights = new LinkedHashMap<>();
    for (String term : keyTerms) {
      long with = sentences.stream().filter(sentence -> sentence.contains(term)).count();
      weights.put(term, Math.log(1 + (double) Math.max(sentences.size(), 1) / Math.max(with, 1)));
    }
    return weights;
  }
}
