package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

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

  /** Largo mínimo tras una terminación ambigua ("-emos", "-ente", "-ent"):
   * con menos, "extremos" quedaría en "extr" y "content" en "cont". */
  public static final int MIN_STEM_AMBIGUOUS = 5;

  /** Largo mínimo en español y portugués tras "-isis", "-xión" o
   * "-presión", contando el reemplazo: "crisis" y "presión" quedan enteras. */
  public static final int MIN_STEM_DERIVED = 6;

  /** Final de un sustantivo en "-ción", "-sión" o "-xión". */
  private static final String ION = "ion";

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
    List<Suffix> spanish = new ArrayList<>(sorted(MIN_STEM,
        "amientos", "imientos", "amiento", "imiento", "aciones", "iciones", "uciones>u", "acion",
        "icion", "ucion>u", "adores", "adoras", "ador", "adora", "mente", "idades", "idad", "ivos",
        "ivas", "ivo", "iva", "ables", "ibles", "able", "ible", "ismos", "ismo", "istas", "ista",
        "ando", "iendo", "ados", "adas", "idos", "idas", "ado", "ada", "ido", "ida", "aron", "ieron",
        "aban", "aba", "ias", "ia", "eos", "eas", "eo", "ea", "ear", "ar", "er", "ir", "an", "en",
        "as", "es", "os", "a", "e", "o",
        // Registro 2026-11-16: conjugaciones, "-bilidad" como "-ble",
        // "-ativo" como el verbo y raíces que cambian de vocal ("resuelve").
        "amos", "abamos", "abas", "iamos", "abilidad", "abilidades", "ibilidad", "ibilidades",
        "ativo", "ativa", "ativos", "ativas", "ativamente", "mision>mit", "misiones>mit",
        "uelve>olv", "uelven>olv", "uelvo>olv", "uelva>olv", "uelvan>olv", "uelto>olv", "uelta>olv",
        "ueltos>olv", "ueltas>olv", "uelvas>olv", "uelves>olv", "igue>egu", "iguen>egu"));
    spanish.addAll(sorted(MIN_STEM_AMBIGUOUS,
        // También cierran otras palabras ("extremos", "compara"): solo con
        // una raíz de 5 letras. Sin "-erá", "-ería" ni "-aría", que rompen
        // "considera" y "binaria".
        "emos", "imos", "is", "aste", "iste", "ara", "aras", "aran", "aramos", "aremos", "ira", "iras",
        "iran", "iremos", "iria", "irias", "irian", "iriamos", "arian", "ariamos", "erian",
        "eriamos", "encia", "encias", "ente", "entes", "iente", "ientes", "entemente", "ientemente",
        "enciar", "enciado", "enciada", "enciados", "enciadas", "enciando", "encian", "ividad",
        "ividades", "ivamente", "uccion>uc", "ucciones>uc", "struccion>stru", "strucciones>stru",
        "accion>act", "acciones>act", "eccion>ect", "ecciones>ect", "iccion>ict", "icciones>ict",
        "pcion>pt", "pciones>pt", "scripcion>scrib", "scripciones>scrib", "rcion>rt", "rciones>rt",
        "vision>vis", "visiones>vis", "cision>cis", "cisiones>cis", "ersion>ert", "ersiones>ert",
        "ension>end", "ensiones>end", "ansion>and", "ansiones>and", "usion>u", "usiones>u",
        "uye>u", "uyen>u", "uyendo>u", "uyo>u", "uyeron>u", "uya>u",
        "uyan>u", "uyas>u", "iende>end", "ienden>end", "ienda>end", "iendan>end", "iendas>end", "ierte>ert",
        "ierten>ert", "ierta>ert", "iertan>ert", "iertas>ert", "ierto>ert", "iertos>ert", "iere>er",
        "ieren>er",
        "scrito>scrib", "scrita>scrib", "scritos>scrib", "scritas>scrib", "scritura>scrib",
        "scrituras>scrib", "ional>ion", "ionales>ion", "ionalidad>ion", "ionalidades>ion",
        "ionalmente>ion"));
    spanish.addAll(sorted(MIN_STEM_DERIVED,
        "isis>iz", "asis>atiz", "esis>etiz", "presion>prim", "presiones>prim", "xion>ct",
        "xiones>ct"));
    SUFFIXES.put(TermLanguage.ES, withShortPlurals(spanish));
    List<Suffix> portuguese = new ArrayList<>(sorted(MIN_STEM,
        "amentos", "imentos", "amento", "imento", "acoes", "icoes", "ucoes>u", "acao", "icao", "ucao>u",
        "adores", "adoras", "ador", "adora", "mente", "idades", "idade", "ivos", "ivas", "ivo", "iva",
        "aveis", "iveis", "avel", "ivel", "ismos", "ismo", "istas", "ista", "ando", "endo", "indo",
        "ados", "adas", "idos", "idas", "ado", "ada", "ido", "ida", "aram", "eram", "iram", "avam",
        "ava", "ias", "ia", "oes", "aes", "aos", "ao", "ar", "er", "ir", "am", "em", "as", "es", "os",
        "a", "e", "o",
        // Registro 2026-11-16: conjugaciones, "-bilidade" como "-ável" y los
        // sustantivos en "-ção" o "-são" que cambian la raíz del verbo.
        "amos", "avamos", "iamos", "iam", "ou", "ei", "eu", "iu", "armos", "ermos", "irmos", "arem",
        "erem", "irem", "arao", "erao", "irao", "aremos", "eremos", "iremos", "ariam", "eriam",
        "iriam", "ariamos", "eriamos", "iriamos", "abilidade", "abilidades", "ibilidade",
        "ibilidades", "ativo", "ativa", "ativos", "ativas", "ativamente", "anca", "ancas",
        "ducao>duz", "ducoes>duz", "ecao>ec", "ecoes>ec", "eccao>ect", "eccoes>ect", "ercao>er",
        "ercoes>er", "usao>u", "usoes>u", "missao>mit", "missoes>mit"));
    portuguese.addAll(sorted(MIN_STEM_AMBIGUOUS,
        // Como en español, solo con una raíz de 5 letras ("extremos",
        // "compara"). Sin "-erá" ni "-aria", que rompen "considera" y
        // "temporaria".
        "emos", "imos", "ara", "aras", "ira", "iras", "encia", "encias", "ente", "entes",
        "entemente", "enciar", "enciado", "enciada", "enciados", "enciadas", "enciando", "enciam",
        "enca", "encas", "ividade", "ividades", "ional>ion", "ionais>ion",
        "ionalidade>ion", "ionalidades>ion", "ionalmente>ion", "ensao>end", "ensoes>end",
        "ersao>ert", "ersoes>ert", "exao>ect", "exoes>ect"));
    portuguese.addAll(sorted(MIN_STEM_DERIVED, "pressao>prim", "pressoes>prim", "ese>etiz",
        "eses>etiz"));
    SUFFIXES.put(TermLanguage.PT, withShortPlurals(portuguese));
    List<Suffix> english = new ArrayList<>(sorted(MIN_STEM_EN_DERIVED,
        "mentations", "mentation", "izations>iz", "ization>iz", "ations", "ation", "tions>t",
        "tion>t", "sions>s", "sion>s", "ments", "ment", "nesses", "ness", "ities", "ity", "ating",
        "ated", "ates", "ate",
        // Registro 2026-11-16: "-ability" como "-able", "-ysis" como "-yze",
        // "-ification" como "-ify" y sustantivos que cambian la raíz.
        "isations>is", "isation>is", "ability", "abilities", "ibility", "ibilities", "able",
        "ables", "ably", "ible", "ibles", "ibly", "ification>ifi", "ifications>ifi", "ysis>yz",
        "yses>yz", "izer>iz", "izers>iz", "yzer>yz", "yzers>yz", "ator", "ators", "olution>olv",
        "olutions>olv", "eduction>educ", "eductions>educ", "oduction>oduc", "oductions>oduc",
        "induction>induc", "inductions>induc", "fusion>fus", "fusions>fus", "ission>it",
        "issions>it", "ative", "atives", "atively", "icity>ic", "ically>ic", "oval>ov", "ovals>ov",
        "ieval>iev", "ievals>iev", "ival>iv", "ivals>iv", "osal>os", "osals>os", "usal>us",
        "usals>us"));
    english.addAll(sorted(MIN_STEM_EN,
        "ings", "ing", "edly", "ed", "ies>i", "ied>i", "ly", "es", "s", "y>i"));
    english.addAll(sorted(MIN_STEM_AMBIGUOUS,
        // También cierran otras palabras ("content", "massive"): solo con una
        // raíz de 5 letras. "-ive" solo tras "t" o "s": "achieve" queda.
        "ence", "ences", "ency", "encies", "ent", "ents", "ently", "ance", "ances", "ancy",
        "ancies", "ant", "ants", "tive>t", "tives>t", "tively>t", "tivity>t", "tivities>t",
        "sive>s", "sives>s", "sively>s", "usion>ud", "usions>ud", "usive>ud", "usively>ud",
        "ension>end", "ensions>end", "ensible>end", "ensibility>end", "version>vert",
        "versions>vert",
        "ional>ion", "ionals>ion", "ionality>ion", "ionally>ion", "ical>ic"));
    english.sort(LONGEST_FIRST);
    SUFFIXES.put(TermLanguage.EN, List.copyOf(english));
  }

  private LightStemmer() { }

  @Override
  public String stem(String word, TermLanguage language) {
    return switch (language) {
      case ES -> spanishStem(word);
      case EN -> englishStem(word);
      case PT -> portugueseStem(word);
    };
  }

  // Un verbo en "-ion" o "-ment" con "-ed" o "-ing" ("versioned",
  // "implemented") se recorta otra vez para quedar como el sustantivo.
  private static String englishStem(String word) {
    String base = EnglishStemRules.baseForm(word);
    Optional<String> exact = EnglishStemRules.exactStem(base);
    if (exact.isPresent()) {
      return exact.get();
    }
    String stem = strip(base, TermLanguage.EN);
    if (!stem.equals(base) && EnglishStemRules.isNounStem(stem)) {
      String noun = EnglishStemRules.noun(stem);
      stem = EnglishStemRules.exactStem(noun).orElse(strip(noun, TermLanguage.EN));
    }
    return EnglishStemRules.familyStem(stem);
  }

  // Un verbo en "-cionar" deja "funcion": se recorta como "função".
  private static String portugueseStem(String word) {
    String base = PortugueseStemRules.withoutNounPlural(word);
    Optional<String> exact = PortugueseStemRules.exactStem(base);
    if (exact.isPresent()) {
      return exact.get();
    }
    String stem = strip(base, TermLanguage.PT);
    if (!stem.equals(base) && stem.endsWith(ION)) {
      String noun = PortugueseStemRules.noun(stem);
      stem = PortugueseStemRules.exactStem(noun).orElse(strip(noun, TermLanguage.PT));
    }
    return PortugueseStemRules.familyStem(stem);
  }

  // Un verbo en "-cionar" deja el sustantivo ("condicionar" -> "condicion"):
  // se recorta otra vez para que quede como "condición".
  private static String spanishStem(String word) {
    String base = SpanishStemRules.withoutNounPlural(SpanishStemRules.withoutClitic(word));
    Optional<String> exact = SpanishStemRules.exactStem(base);
    if (exact.isPresent()) {
      return exact.get();
    }
    String stem = strip(base, TermLanguage.ES);
    if (!stem.equals(base) && stem.endsWith(ION)) {
      stem = SpanishStemRules.exactStem(stem).orElse(strip(stem, TermLanguage.ES));
    }
    return SpanishStemRules.familyStem(stem);
  }

  private static String strip(String word, TermLanguage language) {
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
