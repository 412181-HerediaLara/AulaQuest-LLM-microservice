package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

// Lo que el stemmer del inglés hace además de quitar sufijos (registro
// 2026-11-16): verbos irregulares ("wrote" y "write"), plurales irregulares
// ("indices"), algunos sustantivos de agente ("compiler"), raíces fijas para
// uniones falsas y alias de raíces que cambian ("definition" y "define").
// Todo trabaja sobre palabras ya normalizadas: minúsculas y sin tildes.
/** Reglas del inglés que no son sufijos: formas irregulares y alias. */
final class EnglishStemRules {

  /** Plural regular de las palabras de {@link #BASE_FORMS}. */
  private static final String PLURAL = "s";

  /** Finales de una raíz que se recorta otra vez: "versioned" deja
   * "version" y "implemented" deja "implement". */
  private static final Set<String> NOUN_ENDINGS = Set.of("ion", "ment");

  /** Finales de una raíz que perdió su "e" ("referenced" deja "referenc"):
   * se recorta otra vez con la "e", como "reference". */
  private static final Set<String> SOFT_C_ENDINGS = Set.of("enc", "anc");

  /** La "e" que se devuelve a esas raíces. */
  private static final String SILENT_E = "e";

  /** Raíces con una sola "l" que duplican la "l" al conjugarse:
   * "controlled" y "control". "installed" queda con "ll". */
  private static final Set<String> SINGLE_L = Set.of("control", "cancel", "model", "label",
      "travel", "signal", "level", "channel", "tunnel", "patrol", "propel", "compel", "expel",
      "excel", "total", "fuel");

  /** Final que se reduce a una "l" en {@link #SINGLE_L}. */
  private static final String DOUBLE_L = "ll";

  /** Largo mínimo de una raíz para cambiar su "y" final por "i". */
  private static final int MIN_Y_STEM = 4;

  /** Forma de base de verbos y plurales irregulares y de sustantivos de
   * agente, que después se recorta como cualquier palabra. */
  private static final Map<String, String> BASE_FORMS = baseForms();

  /** Palabras con raíz fija: casos que un sufijo junta o separa mal. */
  private static final Map<String, String> EXACT = exactStems();

  /** Raíces de una misma familia que los sufijos no juntan solos. */
  private static final Map<String, String> ALIASES = Map.ofEntries(
      Map.entry("mainten", "maintain"), Map.entry("subscript", "subscrib"),
      Map.entry("consumpt", "consum"), Map.entry("assumpt", "assum"),
      Map.entry("descript", "describ"), Map.entry("prescript", "prescrib"),
      Map.entry("absorpt", "absorb"), Map.entry("definit", "defin"), Map.entry("addit", "add"),
      Map.entry("repetit", "repeat"), Map.entry("competit", "compet"),
      Map.entry("composit", "compos"), Map.entry("simplic", "simpl"));

  private EnglishStemRules() { }

  /** @param word palabra normalizada
   * @return su forma de base si es irregular ("wrote" -> "write"), o la
   *     misma palabra */
  static String baseForm(String word) {
    String base = BASE_FORMS.get(word);
    if (base != null) {
      return base;
    }
    if (word.endsWith(PLURAL)) {
      return BASE_FORMS.getOrDefault(word.substring(0, word.length() - PLURAL.length()), word);
    }
    return word;
  }

  /** @param word palabra normalizada, en su forma de base
   * @return su raíz fija, si la tiene */
  static Optional<String> exactStem(String word) {
    return Optional.ofNullable(EXACT.get(word));
  }

  /** @param stem raíz que dejaron los sufijos
   * @return si termina como un sustantivo que se recorta otra vez */
  static boolean isNounStem(String stem) {
    return NOUN_ENDINGS.stream().anyMatch(stem::endsWith)
        || SOFT_C_ENDINGS.stream().anyMatch(stem::endsWith);
  }

  /** @param stem raíz de un sustantivo que se recorta otra vez
   * @return la palabra que se recorta: con la "e" si la perdió */
  static String noun(String stem) {
    return SOFT_C_ENDINGS.stream().anyMatch(stem::endsWith) ? stem + SILENT_E : stem;
  }

  /** @param stem raíz que dejaron los sufijos
   * @return la raíz de su familia: alias, una sola "l" y la "y" final
   *     como "i" ("querying" -> "queri", como "queries") */
  static String familyStem(String stem) {
    String family = ALIASES.getOrDefault(stem, stem);
    int last = family.length() - 1;
    if (family.endsWith(DOUBLE_L) && SINGLE_L.contains(family.substring(0, last))) {
      return family.substring(0, last);
    }
    boolean softY = family.length() >= MIN_Y_STEM && family.charAt(last) == 'y'
        && "aeiou".indexOf(family.charAt(last - 1)) < 0;
    return softY ? family.substring(0, last) + "i" : family;
  }

  // Verbos irregulares, plurales irregulares y sustantivos de agente que en
  // programación nombran a quien hace la acción ("parser", "scheduler").
  private static Map<String, String> baseForms() {
    Map<String, String> forms = new HashMap<>();
    addForms(forms, "write", "wrote", "written");
    addForms(forms, "rewrite", "rewrote", "rewritten");
    addForms(forms, "build", "built");
    addForms(forms, "run", "ran");
    addForms(forms, "choose", "chose", "chosen");
    addForms(forms, "throw", "threw", "thrown");
    addForms(forms, "send", "sent");
    addForms(forms, "find", "found");
    addForms(forms, "make", "made");
    addForms(forms, "take", "took", "taken");
    addForms(forms, "give", "gave", "given");
    addForms(forms, "get", "got", "gotten");
    addForms(forms, "forget", "forgot", "forgotten");
    addForms(forms, "hold", "held");
    addForms(forms, "keep", "kept");
    addForms(forms, "mean", "meant");
    addForms(forms, "understand", "understood");
    addForms(forms, "break", "broke", "broken");
    addForms(forms, "begin", "began", "begun");
    addForms(forms, "spend", "spent");
    addForms(forms, "think", "thought");
    addForms(forms, "bring", "brought");
    addForms(forms, "catch", "caught");
    addForms(forms, "know", "knew", "known");
    addForms(forms, "show", "shown");
    addForms(forms, "grow", "grew", "grown");
    addForms(forms, "draw", "drew", "drawn");
    addForms(forms, "hide", "hid", "hidden");
    addForms(forms, "drive", "drove", "driven");
    addForms(forms, "freeze", "froze", "frozen");
    addForms(forms, "fall", "fell", "fallen");
    addForms(forms, "override", "overrode", "overridden");
    addForms(forms, "pay", "paid");
    addForms(forms, "say", "said");
    addForms(forms, "tell", "told");
    addForms(forms, "feel", "felt");
    addForms(forms, "index", "indices");
    addForms(forms, "matrix", "matrices");
    addForms(forms, "vertex", "vertices");
    addForms(forms, "child", "children");
    addForms(forms, "criterion", "criteria");
    addForms(forms, "compile", "compiler");
    addForms(forms, "schedule", "scheduler");
    addForms(forms, "load", "loader");
    addForms(forms, "route", "router");
    addForms(forms, "balance", "balancer");
    addForms(forms, "publish", "publisher");
    addForms(forms, "subscribe", "subscriber");
    addForms(forms, "consume", "consumer");
    addForms(forms, "produce", "producer");
    addForms(forms, "debug", "debugger");
    addForms(forms, "parse", "parser");
    addForms(forms, "read", "reader");
    addForms(forms, "write", "writer");
    addForms(forms, "build", "builder");
    addForms(forms, "handle", "handler");
    addForms(forms, "listen", "listener");
    addForms(forms, "control", "controller");
    addForms(forms, "provide", "provider");
    addForms(forms, "manage", "manager");
    addForms(forms, "map", "mapper");
    addForms(forms, "wrap", "wrapper");
    addForms(forms, "log", "logger");
    addForms(forms, "render", "renderer");
    addForms(forms, "resolve", "resolver");
    addForms(forms, "execute", "executor");
    addForms(forms, "receive", "receiver");
    addForms(forms, "emit", "emitter");
    return Map.copyOf(forms);
  }

  // Verbos en "-ply" que "-ly" recortaría ("apply" -> "app") y palabras que
  // un sufijo junta mal: "important" no es "import", "positive" no es
  // "position" y "experience" no es "experiment".
  private static Map<String, String> exactStems() {
    Map<String, String> stems = new HashMap<>();
    addStem(stems, "appli", "apply", "application", "applications");
    addStem(stems, "compli", "comply");
    addStem(stems, "suppli", "supply");
    addStem(stems, "repli", "reply");
    addStem(stems, "impli", "imply");
    addStem(stems, "multipli", "multiply");
    addStem(stems, "represent", "represent", "represents");
    addStem(stems, "importan", "important", "importance", "importantly");
    addStem(stems, "rational", "rational", "rationally", "rationale");
    addStem(stems, "experienc", "experience", "experiences", "experienced");
    addStem(stems, "positiv", "positive", "positives", "positively");
    addStem(stems, "decid", "decision", "decisions");
    addStem(stems, "divid", "division", "divisions");
    addStem(stems, "collid", "collision", "collisions");
    addStem(stems, "provid", "provision", "provisions");
    addStem(stems, "commission", "commission", "commissions");
    addStem(stems, "dimension", "dimension", "dimensions", "dimensional");
    addStem(stems, "probabl", "probable", "probably", "probability", "probabilities");
    addStem(stems, "portabl", "portable", "portability");
    addStem(stems, "usabl", "usable", "usability");
    addStem(stems, "visibl", "visible", "visibility", "visibly");
    addStem(stems, "mutabl", "mutable", "mutability");
    addStem(stems, "objectiv", "objective", "objectives");
    // "responsability" es el error común de quien habla español o portugués.
    addStem(stems, "responsibl", "responsible", "responsibly", "responsibility",
        "responsibilities", "responsability", "responsabilities");
    addStem(stems, "variabl", "variable", "variables");
    // Quedarían a una letra de otra raíz y la tolerancia a typos las juntaría:
    // "compon" y "compos" (composition), "gradi" y "grad", "intens" e "intend".
    addStem(stems, "component", "component", "components");
    addStem(stems, "gradient", "gradient", "gradients");
    addStem(stems, "intensiv", "intensive", "intensively");
    return Map.copyOf(stems);
  }

  private static void addForms(Map<String, String> forms, String base, String... words) {
    for (String word : words) {
      forms.put(word, base);
    }
  }

  private static void addStem(Map<String, String> stems, String stem, String... words) {
    for (String word : words) {
      stems.put(word, stem);
    }
  }
}
