package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Elige los términos clave contra los que se mide una respuesta: las
 * palabras de contenido de la respuesta modelo, si la hay, más las más
 * repetidas de los fragmentos de referencia.
 */
public final class KeyTerms {

  /** Mínimo de términos que tiene que poder aportar el material. */
  public static final int MIN_FRAGMENT_TERMS = 1;

  /** Términos que aporta como máximo la respuesta modelo: una rúbrica larga
   * no puede diluir la cobertura hasta que ninguna respuesta la alcance. */
  public static final int MAX_REFERENCE_TERMS = 15;

  private KeyTerms() { }

  /** Términos clave sin repetir: los de la respuesta modelo y después los
   * del material, cada grupo por frecuencia y con su tope.
   * @param fragments textos de los fragmentos de referencia
   * @param referenceAnswer respuesta modelo, posiblemente null
   * @param maxFragmentTerms cuántos términos aporta como máximo el material
   * @return los términos clave normalizados */
  public static List<String> of(
      List<String> fragments, String referenceAnswer, int maxFragmentTerms) {
    return of(fragments, referenceAnswer, null, maxFragmentTerms);
  }

  /** Términos clave sin repetir: los de la respuesta modelo, después los del
   * enunciado que aparecen en el material y al final los más repetidos del
   * material, cada grupo con su tope.
   * @param fragments textos de los fragmentos de referencia
   * @param referenceAnswer respuesta modelo, posiblemente null
   * @param statement enunciado de la pregunta, posiblemente null
   * @param maxFragmentTerms cuántos términos aporta como máximo el material
   * @return los términos clave normalizados */
  public static List<String> of(
      List<String> fragments, String referenceAnswer, String statement, int maxFragmentTerms) {
    if (maxFragmentTerms < MIN_FRAGMENT_TERMS) {
      throw new IllegalArgumentException(
          "El material tiene que aportar al menos un término");
    }
    List<String> reference = referenceAnswer == null ? List.of() : List.of(referenceAnswer);
    Set<String> terms = new LinkedHashSet<>(mostFrequent(reference, MAX_REFERENCE_TERMS));
    terms.addAll(statementTerms(statement, fragments));
    terms.addAll(mostFrequent(fragments, maxFragmentTerms));
    return List.copyOf(terms);
  }

  // Un fragmento multi-tema diluye los términos más frecuentes: el enunciado
  // dice sobre qué parte del fragmento se pregunta. Solo cuentan sus palabras
  // que también aparecen en el material.
  private static List<String> statementTerms(String statement, List<String> fragments) {
    if (statement == null || statement.isBlank()) {
      return List.of();
    }
    Set<String> inMaterial = fragments.stream()
        .flatMap(fragment -> AnswerTerms.contentWords(fragment).stream())
        .collect(Collectors.toSet());
    return AnswerTerms.contentWords(statement).stream()
        .filter(inMaterial::contains)
        .distinct()
        .toList();
  }

  // A igual frecuencia gana la que aparece primero: el orden es estable.
  private static List<String> mostFrequent(List<String> fragments, int limit) {
    Map<String, Integer> counts = new LinkedHashMap<>();
    for (String fragment : fragments) {
      for (String word : AnswerTerms.contentWords(fragment)) {
        counts.merge(word, 1, Integer::sum);
      }
    }
    List<Map.Entry<String, Integer>> ranked = new ArrayList<>(counts.entrySet());
    ranked.sort(
        Map.Entry.<String, Integer>comparingByValue(Comparator.reverseOrder()));
    return ranked.stream().limit(limit).map(Map.Entry::getKey).toList();
  }
}
