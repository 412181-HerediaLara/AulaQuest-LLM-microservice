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
 * Elige los términos clave contra los que se mide una respuesta: los de la
 * respuesta modelo, si la hay, y los más repetidos del material, cada grupo
 * con su tope según {@link KeyTermsRules}.
 */
public final class KeyTerms {

  /** Mínimo de términos que tiene que poder aportar el material. */
  public static final int MIN_FRAGMENT_TERMS = 1;

  /** Términos que aporta como máximo la respuesta modelo: una rúbrica larga
   * no puede diluir la cobertura hasta que ninguna respuesta la alcance. */
  public static final int MAX_REFERENCE_TERMS = 15;

  /** Separa las palabras de un término del docente de varias palabras. */
  public static final String WORD_SEPARATOR = " ";

  private KeyTerms() { }

  // Registro 2026-11-19: los términos que dejó el docente reemplazan a los
  // automáticos. Cada uno se lleva a su raíz como las respuestas; uno de varias
  // palabras queda como sus raíces separadas por un espacio. Uno que queda sin
  // palabras de contenido (solo vacías o muy cortas) no cuenta.
  /** @param terms términos del docente, con sus sinónimos
   * @param analyzer idioma y raíz de la pregunta
   * @return los términos, sus sinónimos y cómo los escribió el docente */
  public static TeacherTerms ofTeacher(List<TeacherKeyTerm> terms, TermAnalyzer analyzer) {
    Map<String, String> surface = new LinkedHashMap<>();
    Map<String, List<String>> alternatives = new LinkedHashMap<>();
    for (TeacherKeyTerm term : terms) {
      String key = keyOf(term.term(), analyzer);
      if (key.isEmpty() || surface.containsKey(key)) {
        continue;
      }
      surface.put(key, term.term().strip());
      List<String> synonyms = term.synonyms().stream()
          .map(synonym -> keyOf(synonym, analyzer))
          .filter(synonym -> !synonym.isEmpty() && !synonym.equals(key))
          .distinct()
          .toList();
      if (!synonyms.isEmpty()) {
        alternatives.put(key, synonyms);
      }
    }
    return new TeacherTerms(List.copyOf(surface.keySet()), alternatives, surface);
  }

  private static String keyOf(String text, TermAnalyzer analyzer) {
    return String.join(WORD_SEPARATOR, analyzer.contentWords(text).stream().distinct().toList());
  }

  /** Lo que el corrector necesita de los términos del docente.
   * @param keys términos llevados a su raíz, en el orden del docente
   * @param alternatives sinónimos de cada término, también en raíz
   * @param surface cómo escribió el docente cada término, para mostrarlo */
  public record TeacherTerms(List<String> keys, Map<String, List<String>> alternatives,
      Map<String, String> surface) {

    /** Copia las colecciones. */
    public TeacherTerms {
      keys = List.copyOf(keys);
      alternatives = Map.copyOf(alternatives);
      surface = Map.copyOf(surface);
    }
  }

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

  /** Términos del enunciado y del material, con el tope del material.
   * @param fragments textos de los fragmentos de referencia
   * @param referenceAnswer respuesta modelo, posiblemente null
   * @param statement enunciado de la pregunta, posiblemente null
   * @param maxFragmentTerms cuántos términos aporta como máximo el material
   * @return los términos clave normalizados */
  public static List<String> of(
      List<String> fragments, String referenceAnswer, String statement, int maxFragmentTerms) {
    return of(fragments, referenceAnswer, statement, KeyTermsRules.legacy(maxFragmentTerms, true));
  }

  // Los de la respuesta modelo y después los del material, con el tope según
  // haya o no respuesta modelo. Si sacar el enunciado deja la pregunta sin
  // términos, se usan igual. `//` y no Javadoc: PMD CommentSize.
  /** @param fragments textos de los fragmentos de referencia
   * @param referenceAnswer respuesta modelo, posiblemente null
   * @param statement enunciado de la pregunta, posiblemente null
   * @param rules topes y reglas
   * @return los términos clave normalizados */
  public static List<String> of(
      List<String> fragments, String referenceAnswer, String statement, KeyTermsRules rules) {
    return of(fragments, referenceAnswer, statement, rules, TermAnalyzer.SPANISH);
  }

  // Igual, con las palabras vacías y la raíz del idioma de la pregunta
  // (registro 2026-11-07). Con TermAnalyzer.SPANISH da lo mismo que antes.
  /** @param fragments textos de los fragmentos de referencia
   * @param referenceAnswer respuesta modelo, posiblemente null
   * @param statement enunciado de la pregunta, posiblemente null
   * @param rules topes y reglas
   * @param analyzer cómo se sacan los términos de cada texto
   * @return los términos clave normalizados */
  public static List<String> of(List<String> fragments, String referenceAnswer, String statement,
      KeyTermsRules rules, TermAnalyzer analyzer) {
    Set<String> excluded = rules.excludeStatementTerms()
        ? Set.copyOf(analyzer.contentWords(statement)) : Set.of();
    List<String> reference = referenceAnswer == null ? List.of() : List.of(referenceAnswer);
    // Registro 2026-11-19: sin tope, una palabra clave al final de una respuesta
    // modelo larga ya no queda afuera; el umbral se ajusta al largo.
    int referenceLimit = rules.unlimitedReferenceTerms() ? Integer.MAX_VALUE : MAX_REFERENCE_TERMS;
    List<String> fromReference = mostFrequent(reference, referenceLimit, excluded, analyzer);
    int materialLimit = fromReference.isEmpty()
        ? rules.maxFragmentTerms() : rules.materialTermsWithReference();
    Set<String> terms = new LinkedHashSet<>(fromReference);
    Set<String> fromMaterial = new LinkedHashSet<>();
    if (rules.statementTermsFirst() && excluded.isEmpty()) {
      fromMaterial.addAll(statementTerms(statement, fragments, analyzer));
    }
    fromMaterial.addAll(mostFrequent(fragments, materialLimit, excluded, analyzer));
    terms.addAll(fromMaterial.stream().limit(materialLimit).toList());
    if (terms.isEmpty() && !excluded.isEmpty()) {
      return of(fragments, referenceAnswer, statement, new KeyTermsRules(rules.maxFragmentTerms(),
          rules.materialTermsWithReference(), rules.statementTermsFirst(), false, false,
          rules.unlimitedReferenceTerms()), analyzer);
    }
    if (rules.statementTermsWhenCovered() && !excluded.isEmpty() && !fromReference.isEmpty()) {
      terms.addAll(statementTerms(statement, reference, analyzer));
    }
    return List.copyOf(terms);
  }

  // Registro 2026-11-16: el término del tema suele estar en el enunciado
  // ("normalizar") y en la respuesta modelo ("normalización"). Vuelve, pero
  // CoverageCorrector solo lo cuenta si la respuesta ya cubre otros términos.
  // Solo con respuesta modelo: con el material buscado aprobó una incorrecta.
  /** @param keyTerms términos clave de {@link #of}
   * @param statement enunciado de la pregunta, posiblemente null
   * @param rules las mismas reglas con que se armaron
   * @param analyzer cómo se sacaron los términos
   * @return los términos clave que son del enunciado; vacío si la regla está
   *     apagada o si todos son del enunciado */
  public static Set<String> statementTermsOf(List<String> keyTerms, String statement,
      KeyTermsRules rules, TermAnalyzer analyzer) {
    if (!rules.statementTermsWhenCovered() || !rules.excludeStatementTerms()) {
      return Set.of();
    }
    Set<String> words = Set.copyOf(analyzer.contentWords(statement));
    List<String> fromStatement = keyTerms.stream().filter(words::contains).toList();
    return fromStatement.size() == keyTerms.size() ? Set.of() : Set.copyOf(fromStatement);
  }

  // Un fragmento multi-tema diluye los términos más frecuentes: el enunciado
  // dice sobre qué parte del fragmento se pregunta. Solo cuentan sus palabras
  // que también aparecen en el material.
  private static List<String> statementTerms(
      String statement, List<String> fragments, TermAnalyzer analyzer) {
    if (statement == null || statement.isBlank()) {
      return List.of();
    }
    Set<String> inMaterial = fragments.stream()
        .flatMap(fragment -> analyzer.contentWords(fragment).stream())
        .collect(Collectors.toSet());
    return analyzer.contentWords(statement).stream()
        .filter(inMaterial::contains)
        .distinct()
        .toList();
  }

  // A igual frecuencia gana la que aparece primero: el orden es estable.
  // Las excluidas no ocupan lugar: el tope se cuenta sobre las que quedan.
  private static List<String> mostFrequent(
      List<String> fragments, int limit, Set<String> excluded, TermAnalyzer analyzer) {
    Map<String, Integer> counts = new LinkedHashMap<>();
    for (String fragment : fragments) {
      for (String word : analyzer.contentWords(fragment)) {
        if (!excluded.contains(word)) {
          counts.merge(word, 1, Integer::sum);
        }
      }
    }
    List<Map.Entry<String, Integer>> ranked = new ArrayList<>(counts.entrySet());
    ranked.sort(
        Map.Entry.<String, Integer>comparingByValue(Comparator.reverseOrder()));
    return ranked.stream().limit(limit).map(Map.Entry::getKey).toList();
  }
}
