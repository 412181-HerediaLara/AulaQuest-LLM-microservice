package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

// Qué términos de un texto están negados (registro 2026-11-08, paso 5): los
// que tienen una negación ("no", "never", "não"…) de 1 a 3 palabras antes,
// dentro de la misma oración. Se lee AnswerTerms.words, con las palabras
// vacías, porque "no", "sin" y "ni" lo son en español. Los falsos negadores
// ("no solo… sino", "sin embargo", "not only") no niegan.
/** Detecta los términos negados de un texto. */
public final class Negation {

  /** Palabras que puede haber entre la negación y el término, inclusive. */
  public static final int WINDOW = 3;

  /** Fin de oración o de cláusula: la negación no pasa de una a otra. */
  private static final Pattern CLAUSES = Pattern.compile("[.;:!?¡¿]+");

  /** Negaciones de cada idioma, ya normalizadas. */
  private static final Map<TermLanguage, Set<String>> NEGATORS = Map.of(
      TermLanguage.ES, Set.of("no", "nunca", "jamas", "ni", "sin", "tampoco"),
      TermLanguage.EN, Set.of("not", "no", "never", "without", "cannot"),
      TermLanguage.PT, Set.of("nao", "nunca", "sem", "nem", "jamais"));

  /** Lo que, justo después, vuelve falsa a la negación: "no solo",
   * "sin embargo", "not only", "não apenas". */
  private static final Map<TermLanguage, Set<String>> NOT_NEGATING_BEFORE = Map.of(
      TermLanguage.ES, Set.of("solo", "solamente", "unicamente", "embargo"),
      TermLanguage.EN, Set.of("only", "just", "merely"),
      TermLanguage.PT, Set.of("so", "apenas", "somente"));

  /** Una contracción inglesa ("isn't") queda partida en "isn" y "t". */
  private static final String CONTRACTED_NOT = "t";

  private Negation() { }

  /** Términos afirmados y negados de un texto.
   * @param affirmed términos que aparecen al menos una vez sin negación
   * @param negated términos que aparecen al menos una vez negados */
  public record Polarity(Set<String> affirmed, Set<String> negated) {

    /** Sin términos. */
    public static final Polarity NONE = new Polarity(Set.of(), Set.of());

    /** Copia los conjuntos. */
    public Polarity {
      affirmed = Set.copyOf(affirmed);
      negated = Set.copyOf(negated);
    }
  }

  /** @param texts textos, en orden; los null se saltean
   * @param analyzer idioma y raíz con que se sacan los términos
   * @return cada término, según aparezca afirmado, negado o de las dos formas */
  public static Polarity of(List<String> texts, TermAnalyzer analyzer) {
    Set<String> affirmed = new LinkedHashSet<>();
    Set<String> negated = new LinkedHashSet<>();
    for (String text : texts) {
      if (text != null) {
        for (String clause : CLAUSES.split(text)) {
          collect(AnswerTerms.words(clause), analyzer, affirmed, negated);
        }
      }
    }
    return new Polarity(affirmed, negated);
  }

  /** @param text texto, posiblemente null
   * @param analyzer idioma y raíz con que se sacan los términos
   * @return sus términos afirmados y negados */
  public static Polarity of(String text, TermAnalyzer analyzer) {
    return text == null ? Polarity.NONE : of(List.of(text), analyzer);
  }

  private static void collect(List<String> words, TermAnalyzer analyzer, Set<String> affirmed,
      Set<String> negated) {
    TermLanguage language = analyzer.language();
    int lastNegator = -WINDOW - 1;
    for (int i = 0; i < words.size(); i++) {
      String word = words.get(i);
      if (isNegator(words, i, language)) {
        lastNegator = i;
      } else if (word.length() >= AnswerTerms.MIN_TERM_LENGTH && !language.isStopword(word)) {
        String term = analyzer.stemmer().stem(word, language);
        (i - lastNegator <= WINDOW ? negated : affirmed).add(term);
      }
    }
  }

  private static boolean isNegator(List<String> words, int i, TermLanguage language) {
    String word = words.get(i);
    boolean negator = NEGATORS.get(language).contains(word)
        || language == TermLanguage.EN && CONTRACTED_NOT.equals(word) && i > 0
        && words.get(i - 1).endsWith("n");
    return negator && (i + 1 == words.size()
        || !NOT_NEGATING_BEFORE.get(language).contains(words.get(i + 1)));
  }
}
