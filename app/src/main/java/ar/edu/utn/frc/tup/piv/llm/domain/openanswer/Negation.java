package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

// Qué términos de un texto están negados (registro 2026-11-08, paso 5): los
// que siguen a una negación ("no", "never", "não"…) hasta el fin de la
// cláusula, y los de una cláusula que termina en una ("se guarda jamás").
// Un conector ("y", "pero", "sino") abre otra cláusula: en "no guarda
// estado y usa un token", "token" queda afirmado.
// Se lee AnswerTerms.words, con las palabras vacías, porque "no", "sin" y
// "ni" lo son en español. Los falsos negadores ("no solo… sino", "sin
// embargo", "not only") no niegan; "falso" o "incorrecto" niegan lo que
// sigue y además cuentan como término.
/** Detecta los términos negados de un texto. */
public final class Negation {

  /** Fin de oración o de cláusula: la negación no pasa de una a otra. */
  private static final Pattern CLAUSES = Pattern.compile("[.;:!?¡¿]+");

  /** Conectores que abren otra cláusula, ya normalizados. */
  private static final Map<TermLanguage, Set<String>> CONNECTORS = Map.of(
      TermLanguage.ES, Set.of("y", "e", "pero", "sino", "mientras"),
      TermLanguage.EN, Set.of("and", "but", "whereas", "however"),
      TermLanguage.PT, Set.of("e", "mas", "porem"));

  /** Negaciones de cada idioma, ya normalizadas. */
  private static final Map<TermLanguage, Set<String>> NEGATORS = Map.of(
      TermLanguage.ES, Set.of("no", "nunca", "jamas", "ni", "sin", "tampoco"),
      TermLanguage.EN, Set.of("not", "no", "never", "without", "cannot"),
      TermLanguage.PT, Set.of("nao", "nunca", "sem", "nem", "jamais"));

  /** Palabras con contenido que niegan lo que sigue ("es falso que…"), con
   * sus plurales: "falso positivo" y "falsos positivos" se leen igual. Las
   * de evitar o impedir no están: en práctica bajaban el acuerdo. */
  private static final Map<TermLanguage, Set<String>> NEGATING_WORDS = Map.of(
      TermLanguage.ES, Set.of("falso", "falsa", "falsos", "falsas", "incorrecto", "incorrecta",
          "incorrectos", "incorrectas"),
      TermLanguage.EN, Set.of("false", "incorrect", "lack", "lacks"),
      TermLanguage.PT, Set.of("falso", "falsa", "falsos", "falsas", "incorreto", "incorreta",
          "incorretos", "incorretas"));

  /** Lo que, justo después, vuelve falsa a la negación: "no solo",
   * "sin embargo", "not only", "não apenas". */
  private static final Map<TermLanguage, Set<String>> NOT_NEGATING_BEFORE = Map.of(
      TermLanguage.ES, Set.of("solo", "solamente", "unicamente", "embargo"),
      TermLanguage.EN, Set.of("only", "just", "merely"),
      TermLanguage.PT, Set.of("so", "apenas", "somente"));

  /** Lo que, justo antes de una negación al final, la vuelve una opción y no
   * una negación: "si se guarda o no", "whether or not". */
  private static final Map<TermLanguage, String> ALTERNATIVE = Map.of(
      TermLanguage.ES, "o", TermLanguage.EN, "or", TermLanguage.PT, "ou");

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
          collectClauses(AnswerTerms.words(clause), analyzer, affirmed, negated);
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

  private static void collectClauses(List<String> words, TermAnalyzer analyzer,
      Set<String> affirmed, Set<String> negated) {
    Set<String> connectors = CONNECTORS.get(analyzer.language());
    int from = 0;
    for (int i = 0; i <= words.size(); i++) {
      if (i == words.size() || connectors.contains(words.get(i))) {
        collect(words.subList(from, i), analyzer, affirmed, negated);
        from = i + 1;
      }
    }
  }

  // Los términos antes de la primera negación quedan afirmados, salvo que la
  // cláusula termine en una negación: entonces los niega a ellos.
  private static void collect(List<String> words, TermAnalyzer analyzer, Set<String> affirmed,
      Set<String> negated) {
    TermLanguage language = analyzer.language();
    List<String> beforeNegation = new ArrayList<>();
    boolean negating = false;
    for (int i = 0; i < words.size(); i++) {
      String word = words.get(i);
      if (NEGATING_WORDS.get(language).contains(word)) {
        affirmed.add(analyzer.stemmer().stem(word, language));
        negating = true;
      } else if (isNegator(words, i, language)) {
        if (!negating && closesClause(words, i, language)) {
          negated.addAll(beforeNegation);
          beforeNegation.clear();
        }
        negating = true;
      } else if (isTerm(word, language)) {
        (negating ? negated : beforeNegation).add(analyzer.stemmer().stem(word, language));
      }
    }
    affirmed.addAll(beforeNegation);
  }

  private static boolean isTerm(String word, TermLanguage language) {
    return word.length() >= AnswerTerms.MIN_TERM_LENGTH && !language.isStopword(word);
  }

  // Una negación sin términos después cierra la cláusula ("se guarda
  // jamás"), salvo que sea una opción ("o no").
  private static boolean closesClause(List<String> words, int i, TermLanguage language) {
    for (int next = i + 1; next < words.size(); next++) {
      if (isTerm(words.get(next), language)) {
        return false;
      }
    }
    return i == 0 || !ALTERNATIVE.get(language).equals(words.get(i - 1));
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
