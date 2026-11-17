package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

// Lo que el stemmer del español hace además de quitar sufijos: el pronombre
// pegado ("validarlo"), las familias de verbos cortos o con raíz irregular
// ("prueba" y "probar", "corrige" y "corrección") y la "z" que pasa a "c"
// ("luz" y "luces", "analizar" y "analice"). Todo trabaja sobre palabras ya
// normalizadas: minúsculas y sin tildes.
/** Reglas del español que no son sufijos: pronombres, excepciones y alias. */
final class SpanishStemRules {

  /** Pronombres que se pegan al infinitivo o al gerundio, del más largo
   * al más corto. */
  private static final List<String> CLITICS = List.of("los", "las", "les", "lo", "la", "le", "se");

  /** Finales del verbo al que se pega un pronombre: "validar-lo" y
   * "validando-lo". */
  private static final List<String> CLITIC_HOSTS = List.of("ar", "er", "ir", "ando", "iendo", "yendo");

  /** Largo mínimo del verbo sin el pronombre: con menos, "perla"
   * perdería "la". */
  private static final int MIN_CLITIC_HOST = 5;

  /** Palabras en "-erse" que no son un verbo con "se": "reverse" no es
   * "rever" ni "converse" es "conver". */
  private static final Set<String> NOT_CLITIC = Set.of("reverse", "universe", "inverse", "traverse",
      "diverse", "converse", "adverse", "disperse", "immerse");

  /** Sustantivos y adjetivos en "-amo" e "-imo" cuyo plural parece un verbo
   * ("reclamos", "legítimos"): solo pierden la "s". */
  private static final Set<String> PLURAL_NOUNS = Set.of("reclamo", "prestamo", "balsamo",
      "kilogramo", "miligramo", "centigramo", "legitimo", "ilegitimo", "penultimo", "antepenultimo",
      "maritimo");

  /** Finales de plural que ningún verbo tiene ("sinónimos", "milésimos"):
   * la palabra solo pierde la "s". "-gramos" no, por "logramos". */
  private static final List<String> NOUN_PLURAL_ENDINGS = List.of("onimos", "esimos");

  /** La "s" que pierden esos plurales. */
  private static final String PLURAL = "s";

  /** Letra que se cambia al final de una raíz: "luz" y "luces" quedan
   * en "luc". */
  private static final char SOFT_Z = 'z';

  /** Lo que queda en lugar de la "z" final. */
  private static final char HARD_C = 'c';

  /** Largo mínimo de una raíz para cambiar su "z" final: "z" queda. */
  private static final int MIN_SOFT_Z_STEM = 3;

  /** Palabras con raíz fija: verbos cortos y casos que un sufijo junta o
   * separa mal. */
  private static final Map<String, String> EXACT = exactStems();

  /** Raíces de una misma familia que los sufijos no juntan solos. */
  private static final Map<String, String> ALIASES = Map.ofEntries(
      // Raíces irregulares (o -> ue, e -> ie, e -> i, g -> cc).
      Map.entry("prueb", "prob"), Map.entry("pued", "poder"), Map.entry("podem", "poder"),
      Map.entry("podr", "poder"), Map.entry("muev", "mover"), Map.entry("movem", "mover"),
      Map.entry("movimient", "mover"), Map.entry("volvem", "volv"), Map.entry("cierr", "cerr"),
      Map.entry("piens", "pens"), Map.entry("encuentr", "encontr"), Map.entry("muestr", "mostr"),
      Map.entry("demuestr", "demostr"), Map.entry("recuerd", "record"), Map.entry("sigu", "segu"),
      Map.entry("seguim", "segu"), Map.entry("sirv", "serv"), Map.entry("servim", "serv"),
      Map.entry("sient", "sent"), Map.entry("sentim", "sent"), Map.entry("despliegu", "despleg"),
      Map.entry("elig", "elect"), Map.entry("eleg", "elect"), Map.entry("elegim", "elect"),
      Map.entry("corrig", "correg"), Map.entry("corrector", "correg"),
      Map.entry("dirig", "direccion"), Map.entry("proteg", "protect"), Map.entry("restring", "restrict"),
      Map.entry("interrump", "interrupt"), Map.entry("abstr", "abstract"), Map.entry("compos", "compon"),
      Map.entry("compuest", "compon"), Map.entry("resolu", "resolv"), Map.entry("devolu", "devolv"),
      // El sufijo deja otra raíz que el verbo ("ejecución", "ejecutar").
      Map.entry("ejecu", "ejecut"), Map.entry("herenc", "hered"), Map.entry("exprim", "expres"),
      Map.entry("anal", "analiz"), Map.entry("analitic", "analiz"));

  private SpanishStemRules() { }

  /** @param word palabra normalizada
   * @return la palabra sin el pronombre pegado al verbo, o la misma */
  static String withoutClitic(String word) {
    if (NOT_CLITIC.contains(word)) {
      return word;
    }
    for (String clitic : CLITICS) {
      if (word.endsWith(clitic)) {
        String host = word.substring(0, word.length() - clitic.length());
        if (host.length() >= MIN_CLITIC_HOST && CLITIC_HOSTS.stream().anyMatch(host::endsWith)) {
          return host;
        }
      }
    }
    return word;
  }

  /** @param word palabra normalizada, sin pronombre
   * @return el singular si es el plural de un sustantivo en "-amo" o
   *     "-imo", o la misma palabra */
  static String withoutNounPlural(String word) {
    if (!word.endsWith(PLURAL)) {
      return word;
    }
    String singular = word.substring(0, word.length() - PLURAL.length());
    boolean noun = PLURAL_NOUNS.contains(singular) || NOUN_PLURAL_ENDINGS.stream().anyMatch(word::endsWith);
    return noun ? singular : word;
  }

  /** @param word palabra normalizada, sin pronombre
   * @return su raíz fija, si la tiene */
  static Optional<String> exactStem(String word) {
    return Optional.ofNullable(EXACT.get(word));
  }

  /** @param stem raíz que dejaron los sufijos
   * @return la raíz de su familia, o la misma sin la "z" final */
  static String familyStem(String stem) {
    String family = ALIASES.getOrDefault(stem, stem);
    int last = family.length() - 1;
    return endsInSoftZ(family) ? family.substring(0, last) + HARD_C : family;
  }

  // Solo con 3 letras o más y sin "zz": "z" y "jazz" quedan como están.
  private static boolean endsInSoftZ(String stem) {
    int last = stem.length() - 1;
    return stem.length() >= MIN_SOFT_Z_STEM && stem.charAt(last) == SOFT_Z
        && stem.charAt(last - 1) != SOFT_Z;
  }

  // Verbos de raíz corta, que los sufijos no tocan ("usa", "crea", "lee"), y
  // palabras que una regla general junta o separa mal: "siguiente" no es
  // "seguir", "recurso" no es "recursión" y "excepto" no es "excepción".
  // "crear" no incluye "cree" ni "creo", que son de "creer".
  private static Map<String, String> exactStems() {
    Map<String, String> stems = new HashMap<>();
    addFamily(stems, "usar", "us", "ar", "o", "a", "as", "an", "amos", "ado", "ada", "ados", "adas", "ando",
        "aba", "aban", "aron", "e", "en", "emos", "ara", "aran", "aria", "arian");
    addFamily(stems, "crear", "cre", "ar", "a", "as", "an", "amos", "ado", "ada", "ados", "adas", "ando",
        "aba", "aban", "aron", "ara", "aran", "aria", "acion", "aciones", "ador", "adores");
    addFamily(stems, "leer", "le", "er", "e", "es", "en", "emos", "o", "ido", "ida", "idos", "idas",
        "yendo", "ia", "ian", "yo", "yeron", "era", "eria", "ctura", "cturas", "ctor", "ctores");
    addFamily(stems, "extract", "extra", "er", "e", "en", "emos", "ido", "ida", "idos", "idas", "yendo");
    addFamily(stems, "siguient", "siguiente", "", "s");
    addFamily(stems, "direccion", "direccion", "", "es");
    addFamily(stems, "dimension", "dimension", "", "es");
    addFamily(stems, "decid", "decision", "", "es");
    addFamily(stems, "divid", "division", "", "es");
    addFamily(stems, "contrast", "contraste", "", "s");
    addFamily(stems, "correg", "correccion", "", "es");
    addFamily(stems, "proyeccion", "proyeccion", "", "es");
    addFamily(stems, "internacion", "internacional", "", "es");
    addFamily(stems, "excepto", "excepto", "");
    addFamily(stems, "racional", "racional", "", "es", "idad");
    addFamily(stems, "corrient", "corriente", "", "s");
    addFamily(stems, "comision", "comision", "", "es");
    addFamily(stems, "marzo", "marzo", "");
    addFamily(stems, "poliz", "poliza", "", "s");
    addFamily(stems, "suelt", "suelt", "o", "a", "os", "as");
    addFamily(stems, "tentativ", "tentativ", "o", "a", "os", "as", "amente");
    addFamily(stems, "excelent", "excelente", "", "s", "mente");
    addFamily(stems, "tradicion", "tradicion", "", "es", "al", "ales", "almente");
    addFamily(stems, "contraccion", "contraccion", "", "es");
    addFamily(stems, "colectiv", "colectiv", "o", "a", "os", "as", "amente", "idad");
    addFamily(stems, "probabil", "probab", "le", "les", "lemente", "ilidad", "ilidades");
    addFamily(stems, "recursiv", "recursi", "on", "ones", "vo", "va", "vos", "vas", "vidad", "vamente");
    return Map.copyOf(stems);
  }

  private static void addFamily(Map<String, String> stems, String stem, String root, String... endings) {
    for (String ending : endings) {
      stems.put(root + ending, stem);
    }
  }
}
