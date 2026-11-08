package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Stemmer liviano propio para español, inglés y portugués (registro 2026-11-07,
 * paso 3): quita el sufijo más largo de una lista corta y después una vocal
 * final, sin diccionario ni dependencias. Junta "monitorear", "monitoreo" y
 * "monitoreado" en "monitor". La raíz conserva al menos una vocal y un largo
 * mínimo, así una palabra corta no se reduce a algo que no dice nada.
 */
public final class LightStemmer implements TermStemmer {

  /** Instancia compartida: no guarda estado. */
  public static final LightStemmer INSTANCE = new LightStemmer();

  /** Largo mínimo de una raíz en español y portugués. */
  public static final int MIN_STEM = 4;

  /** Largo mínimo de la raíz de un plural corto en español y portugués:
   * "datos" -> "dato", "redes" -> "red". */
  public static final int MIN_STEM_PLURAL = 3;

  /** Largo mínimo de una raíz en inglés tras un plural o una flexión verbal. */
  public static final int MIN_STEM_EN = 3;

  /** Largo mínimo en inglés tras un sufijo derivativo ("-ate", "-ion"): con
   * menos, "update" quedaría en "upd". */
  public static final int MIN_STEM_EN_DERIVED = 4;

  /** Sufijos verbales del inglés tras los que se simplifica una consonante
   * doble: "logged" -> "log", "splitting" -> "split". */
  private static final List<String> VERB_SUFFIXES = List.of("ed", "edly", "ing", "ings");

  /** Separa un sufijo de su reemplazo en la lista ("ies>i"). */
  private static final String REPLACE = ">";

  /** Orden en que se prueban los sufijos: gana el más largo. */
  private static final Comparator<Suffix> LONGEST_FIRST =
      Comparator.comparingInt((Suffix s) -> s.suffix().length()).reversed();

  /** Sufijos de cada idioma, del más largo al más corto. */
  private static final Map<TermLanguage, List<Suffix>> SUFFIXES = new EnumMap<>(TermLanguage.class);

  static {
    SUFFIXES.put(TermLanguage.ES, withShortPlurals(sorted(MIN_STEM,
        "amientos", "imientos", "amiento", "imiento", "aciones", "iciones", "uciones", "acion",
        "icion", "ucion", "adores", "adoras", "ador", "adora", "mente", "idades", "idad", "ivos",
        "ivas", "ivo", "iva", "ables", "ibles", "able", "ible", "ismos", "ismo", "istas", "ista",
        "ando", "iendo", "ados", "adas", "idos", "idas", "ado", "ada", "ido", "ida", "aron", "ieron",
        "aban", "aba", "ias", "ia", "eos", "eas", "eo", "ea", "ear", "ar", "er", "ir", "an", "en",
        "as", "es", "os", "a", "e", "o")));
    SUFFIXES.put(TermLanguage.PT, withShortPlurals(sorted(MIN_STEM,
        "amentos", "imentos", "amento", "imento", "acoes", "icoes", "ucoes", "acao", "icao", "ucao",
        "adores", "adoras", "ador", "adora", "mente", "idades", "idade", "ivos", "ivas", "ivo", "iva",
        "aveis", "iveis", "avel", "ivel", "ismos", "ismo", "istas", "ista", "ando", "endo", "indo",
        "ados", "adas", "idos", "idas", "ado", "ada", "ido", "ida", "aram", "eram", "iram", "avam",
        "ava", "ias", "ia", "oes", "aes", "aos", "ao", "ar", "er", "ir", "am", "em", "as", "es", "os",
        "a", "e", "o")));
    List<Suffix> english = new ArrayList<>(sorted(MIN_STEM_EN_DERIVED,
        "mentations", "mentation", "izations", "ization", "ations", "ation", "tions>t", "tion>t",
        "sions>s", "sion>s", "ments", "ment", "nesses", "ness", "ities", "ity", "ating", "ated",
        "ates", "ate"));
    english.addAll(sorted(MIN_STEM_EN,
        "ings", "ing", "edly", "ed", "ies>i", "ied>i", "ly", "es", "s", "y>i"));
    english.sort(LONGEST_FIRST);
    SUFFIXES.put(TermLanguage.EN, List.copyOf(english));
  }

  private LightStemmer() { }

  @Override
  public String stem(String word, TermLanguage language) {
    int minStem = language == TermLanguage.EN ? MIN_STEM_EN : MIN_STEM;
    if (word.length() <= minStem) {
      return word;
    }
    String stem = word;
    for (Suffix suffix : SUFFIXES.get(language)) {
      String candidate = suffix.strip(word);
      if (candidate != null && isStem(candidate, suffix, language)) {
        stem = language == TermLanguage.EN && VERB_SUFFIXES.contains(suffix.suffix())
            ? withoutDoubleConsonant(candidate) : candidate;
        break;
      }
    }
    return withoutFinalVowel(stem, minStem, language);
  }

  private static boolean isStem(String candidate, Suffix suffix, TermLanguage language) {
    if (candidate.length() < suffix.minStem() || !hasVowel(candidate)) {
      return false;
    }
    char last = candidate.charAt(candidate.length() - 1);
    return switch (language) {
      case EN -> isEnglishStem(candidate, suffix.suffix(), last);
      case ES, PT -> suffix.minStem() != MIN_STEM_PLURAL || isShortPlural(suffix.suffix(), last);
    };
  }

  // La "s" de "class", "status" o "analysis" no es plural, y la "y" tras una
  // vocal queda: "array" y "arrays" -> "array".
  private static boolean isEnglishStem(String candidate, String suffix, char last) {
    return switch (suffix) {
      case "s" -> "siu".indexOf(last) < 0;
      case "y" -> !isVowel(candidate.charAt(candidate.length() - 2));
      default -> true;
    };
  }

  // Plural de una palabra corta: "datos" -> "dato" (vocal + s) y "redes" ->
  // "red" (consonante + es). Así "analisis" o "bases" no se recortan de más.
  private static boolean isShortPlural(String suffix, char last) {
    return "s".equals(suffix) ? "aeo".indexOf(last) >= 0 : !isVowel(last) && last != 's';
  }

  // "monitoreado" -> "monitore" -> "monitor"; en inglés solo la "e" muda.
  private static String withoutFinalVowel(String stem, int minStem, TermLanguage language) {
    if (stem.length() <= minStem) {
      return stem;
    }
    char last = stem.charAt(stem.length() - 1);
    boolean strip = language == TermLanguage.EN ? last == 'e' : "aeio".indexOf(last) >= 0;
    return strip ? stem.substring(0, stem.length() - 1) : stem;
  }

  // Como Porter, salvo "ll", "ss" y "zz": "installed" -> "install".
  private static String withoutDoubleConsonant(String stem) {
    int length = stem.length();
    char last = stem.charAt(length - 1);
    boolean doubled = length > MIN_STEM_EN && last == stem.charAt(length - 2)
        && "aeiouylsz".indexOf(last) < 0;
    return doubled ? stem.substring(0, length - 1) : stem;
  }

  private static boolean hasVowel(String text) {
    for (int i = 0; i < text.length(); i++) {
      if ("aeiouy".indexOf(text.charAt(i)) >= 0) {
        return true;
      }
    }
    return false;
  }

  private static boolean isVowel(char letter) {
    return "aeiou".indexOf(letter) >= 0;
  }

  // Los plurales cortos van después de los sufijos de la lista: solo se usan
  // si ninguno deja una raíz de MIN_STEM letras.
  private static List<Suffix> withShortPlurals(List<Suffix> suffixes) {
    List<Suffix> all = new ArrayList<>(suffixes);
    all.addAll(sorted(MIN_STEM_PLURAL, "es", "s"));
    all.sort(LONGEST_FIRST);
    return List.copyOf(all);
  }

  private static List<Suffix> sorted(int minStem, String... rules) {
    return Arrays.stream(rules).map(rule -> Suffix.parse(rule, minStem)).sorted(LONGEST_FIRST)
        .toList();
  }

  /**
   * Un sufijo, lo que queda en su lugar y la raíz mínima que deja.
   *
   * @param suffix terminación que se quita ("ies")
   * @param replacement lo que queda en su lugar ("i"), o vacío
   * @param minStem largo mínimo de la raíz que deja
   */
  private record Suffix(String suffix, String replacement, int minStem) {

    static Suffix parse(String rule, int minStem) {
      int at = rule.indexOf(REPLACE);
      return at < 0 ? new Suffix(rule, "", minStem)
          : new Suffix(rule.substring(0, at), rule.substring(at + 1), minStem);
    }

    /**
     * Quita el sufijo de una palabra.
     *
     * @param word palabra a recortar
     * @return la palabra sin el sufijo, o null si no termina así
     */
    String strip(String word) {
      return word.endsWith(suffix)
          ? word.substring(0, word.length() - suffix.length()) + replacement : null;
    }
  }
}
