package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

// Lo que el stemmer del portugués hace además de quitar sufijos (registro
// 2026-11-16): plurales que parecen un verbo ("legítimos"), verbos cortos o
// irregulares ("faz", "pode", "lê"), uniones falsas y alias de raíces que
// cambian ("corrige" y "correção"). Trabaja sobre palabras normalizadas.
/** Reglas del portugués que no son sufijos: plurales, excepciones y alias. */
final class PortugueseStemRules {

  /** Adjetivos en "-imo" cuyo plural parece un verbo ("legítimos"): solo
   * pierden la "s". */
  private static final Set<String> PLURAL_NOUNS = Set.of("legitimo", "ilegitimo", "penultimo",
      "antepenultimo", "maritimo");

  /** Finales de plural que ningún verbo tiene ("sinônimos", "milésimos"):
   * la palabra solo pierde la "s". */
  private static final List<String> NOUN_PLURAL_ENDINGS = List.of("onimos", "esimos");

  /** La "s" que pierden esos plurales. */
  private static final String PLURAL = "s";

  /** Final de la raíz de un verbo en "-cionar" o "-sionar". */
  private static final String VERB_ION = "ion";

  /** Lo que la reemplaza para recortarla como el sustantivo ("-ção"). */
  private static final String NOUN_ION = "ao";

  /** Plural del sustantivo en "-ção" ("-ções"). */
  private static final String NOUN_PLURAL = "oes";

  /** Palabras con raíz fija: verbos cortos y casos que un sufijo junta o
   * separa mal. */
  private static final Map<String, String> EXACT = exactStems();

  /** Raíces de una misma familia que los sufijos no juntan solos. */
  private static final Map<String, String> ALIASES = Map.ofEntries(
      Map.entry("corrig", "correc"), Map.entry("proteg", "protec"), Map.entry("dirig", "direc"),
      Map.entry("extend", "estend"), Map.entry("exprim", "express"), Map.entry("execu", "execut"),
      Map.entry("resolu", "resolv"), Map.entry("devolu", "devolv"), Map.entry("heranc", "herd"),
      Map.entry("abstrat", "abstr"), Map.entry("injet", "injec"), Map.entry("escrit", "escrev"),
      Map.entry("excepc", "excec"), Map.entry("simplic", "simpl"), Map.entry("anal", "analis"));

  private PortugueseStemRules() { }

  /** @param word palabra normalizada
   * @return el singular si es el plural de un adjetivo en "-imo", o la
   *     misma palabra */
  static String withoutNounPlural(String word) {
    if (!word.endsWith(PLURAL)) {
      return word;
    }
    String singular = word.substring(0, word.length() - PLURAL.length());
    boolean noun = PLURAL_NOUNS.contains(singular) || NOUN_PLURAL_ENDINGS.stream().anyMatch(word::endsWith);
    return noun ? singular : word;
  }

  /** @param word palabra normalizada
   * @return su raíz fija, si la tiene */
  static Optional<String> exactStem(String word) {
    return Optional.ofNullable(EXACT.get(word));
  }

  /** @param verbStem raíz de un verbo en "-cionar" ("funcion")
   * @return el sustantivo que le corresponde ("funcao") */
  static String noun(String verbStem) {
    return verbStem.substring(0, verbStem.length() - VERB_ION.length()) + NOUN_ION;
  }

  /** @param stem raíz que dejaron los sufijos
   * @return la raíz de su familia, o la misma */
  static String familyStem(String stem) {
    return ALIASES.getOrDefault(stem, stem);
  }

  // Verbos cortos que los sufijos no tocan ("usa", "cria", "lê", "faz") y
  // palabras que una regla general junta mal: "decisão" sí es "decidir",
  // pero "projeção" no es "projeto" y "experiência" no es "experimento".
  private static Map<String, String> exactStems() {
    Map<String, String> stems = new HashMap<>();
    addFamily(stems, "us", "us", "ar", "o", "a", "as", "am", "amos", "ado", "ada", "ados", "adas",
        "ando", "ou", "ei", "aram", "ava", "avam", "e", "em", "ara", "arao", "aria", "ariam");
    addFamily(stems, "cri", "cri", "ar", "a", "as", "am", "amos", "ado", "ada", "ados", "adas",
        "ando", "ou", "ei", "aram", "acao", "acoes", "ador", "adores");
    addFamily(stems, "ler", "", "ler", "le", "leem", "lemos", "lido", "lida", "lidos",
        "lidas", "lendo", "leu", "lia", "liam", "leitura", "leituras", "leitor", "leitores");
    addFamily(stems, "faz", "", "fazer", "faz", "fazem", "fazemos", "fazendo", "fazia", "faziam",
        "fez", "fizeram", "fizemos", "feito", "feita", "feitos", "feitas", "fara", "farao", "faria");
    addFamily(stems, "pod", "", "poder", "pode", "podem", "podemos", "pude", "pudemos",
        "puderam", "podia", "podiam", "podendo", "podera", "poderia", "poderiam", "puder");
    addFamily(stems, "traz", "", "trazer", "traz", "trazem", "trazemos", "trouxe", "trouxeram",
        "trazido", "trazendo");
    addFamily(stems, "constru", "", "constroi", "constroem");
    addNoun(stems, "decid", "decis");
    addNoun(stems, "divid", "divis");
    addNoun(stems, "comissao", "comiss");
    addNoun(stems, "dimensao", "dimens");
    addFamily(stems, "dimensao", "dimens", "ional", "ionais");
    addNoun(stems, "projecao", "projec");
    addNoun(stems, "transac", "transac");
    addNoun(stems, "partic", "partic");
    addNoun(stems, "opc", "opc");
    addFamily(stems, "experienc", "experienc", "ia", "ias");
    addFamily(stems, "racional", "racion", "al", "ais");
    addFamily(stems, "component", "component", "e", "es");
    addFamily(stems, "internacional", "internacion", "al", "ais");
    addFamily(stems, "portavel", "port", "avel", "aveis", "abilidade");
    addFamily(stems, "provavel", "prov", "avel", "aveis", "avelmente");
    addFamily(stems, "interag", "inter", "agir", "age", "ativo", "ativa", "ativos", "ativas",
        "atividade");
    addNoun(stems, "recursiv", "recurs");
    addFamily(stems, "recursiv", "recurs", "ivo", "iva", "ivos", "ivas", "ividade",
        "ivamente");
    return Map.copyOf(stems);
  }

  // El sustantivo en "-ção" o "-são" y su plural en "-ções" o "-sões".
  private static void addNoun(Map<String, String> stems, String stem, String root) {
    addFamily(stems, stem, root, NOUN_ION, NOUN_PLURAL);
  }

  private static void addFamily(Map<String, String> stems, String stem, String root, String... endings) {
    for (String ending : endings) {
      stems.put(root + ending, stem);
    }
  }
}
