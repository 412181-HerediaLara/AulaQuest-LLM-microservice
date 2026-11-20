package ar.edu.utn.frc.tup.piv.llm.openanswer.corpus;

import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.CorrectionVerdict;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.CoverageCorrector;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.CoverageRules;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.CoverageTolerance;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.KeyTerms;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.KeyTermsRules;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.TeacherKeyTerm;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.LanguageDetector;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.LightStemmer;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.TermAnalyzer;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.TermLanguage;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.TermStemmer;
import ar.edu.utn.frc.tup.piv.llm.openanswer.corpus.LexicalCorpus.Case;
import ar.edu.utn.frc.tup.piv.llm.openanswer.corpus.LexicalCorpus.Kind;
import ar.edu.utn.frc.tup.piv.llm.openanswer.corpus.LexicalCorpus.Language;
import ar.edu.utn.frc.tup.piv.llm.openanswer.corpus.LexicalCorpus.Level;
import ar.edu.utn.frc.tup.piv.llm.openanswer.corpus.LexicalCorpus.Question;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Mide el camino sin IA sobre el acervo léxico, con la misma cobertura de términos que producción, y lo compara
 * con la línea de base. Cada caso se mide dos veces: con la respuesta modelo y solo con el material.
 */
final class LexicalCorpusReport {

  /** Umbrales de hoy, los de {@code llm.open-answer.*} en {@code application.yml}. */
  static final CoverageTolerance TOLERANCE = OpenAnswerCorpusReport.DEFAULT_TOLERANCE;

  /** Términos que aporta el material, {@code llm.open-answer.max-fragment-terms}. */
  static final int MAX_FRAGMENT_TERMS = OpenAnswerCorpusReport.MAX_FRAGMENT_TERMS;

  /** Reglas de los términos clave de producción, las de {@code llm.open-answer.*}: con respuesta
   * modelo el material no suma y el enunciado no cuenta (registro 2026-11-06), salvo junto a otro
   * término (registro 2026-11-16), y la respuesta modelo aporta todos sus términos, sin el tope de 15
   * (registro 2026-11-19). {@code LexicalCorpusReportTest} controla que coincidan con
   * {@code application.yml}. */
  static final KeyTermsRules RULES = new KeyTermsRules(MAX_FRAGMENT_TERMS, 0, true, true, true, true);

  /** Las reglas de antes del 2026-11-19, con el tope de 15 en la respuesta modelo, para comparar. */
  static final KeyTermsRules CAPPED_RULES = new KeyTermsRules(MAX_FRAGMENT_TERMS, 0, true, true, true, false);

  /** Si los umbrales bajan con el largo de la respuesta modelo, {@code llm.open-answer.coverage.length-adjusted}
   * (registro 2026-11-19). */
  static final boolean LENGTH_ADJUSTED = true;

  /** Desde cuántos términos bajan los umbrales, {@code llm.open-answer.coverage.long-reference-terms}. */
  static final int LONG_REFERENCE_TERMS = 15;

  /** Lo menos que se exige de la aceptación, {@code llm.open-answer.coverage.min-length-factor}. */
  static final double MIN_LENGTH_FACTOR = 0.6;

  /** Si se detecta el idioma, {@code llm.open-answer.language.detect}: encendido por defecto junto con el
   * stemmer propio (registro 2026-11-07, paso 3). */
  static final boolean DETECT_LANGUAGE = true;

  /** Raíz de cada término con la detección encendida, la de {@code OpenAnswerCorrectionService}. */
  static final TermStemmer STEMMER = LightStemmer.INSTANCE;

  /** Si un término negado deja de contar, {@code llm.open-answer.coverage.negation}: encendido por
   * defecto (registro 2026-11-08, paso 5). */
  static final boolean NEGATION = true;

  /** Si los términos pesan por su rareza, {@code llm.open-answer.coverage.term-weights}: apagado
   * (registro 2026-11-08, paso 5). */
  static final boolean TERM_WEIGHTS = false;

  private LexicalCorpusReport() { }

  /** Con qué referencia corrige el léxico. */
  enum Scenario {
    /** El profesor cargó la respuesta modelo: términos de ella y del material. */
    WITH_REFERENCE("with_reference", "Con respuesta modelo"),
    /** Sin respuesta modelo: los términos salen solo del material. */
    MATERIAL_ONLY("material_only", "Solo material");

    private final String key;
    private final String label;

    Scenario(String keyParam, String labelParam) {
      this.key = keyParam;
      this.label = labelParam;
    }

    /** @return el nombre en la línea de base */
    String key() {
      return key;
    }

    /** @return el nombre en el informe */
    String label() {
      return label;
    }
  }

  /** Lo que sugiere el léxico: los tres niveles más "sin material". */
  enum Suggested { CORRECT, PARTIAL, INCORRECT, NO_SUPPORT }

  /** Cuentas de un grupo de casos. */
  record Tally(int total, int agreed, List<String> falseCorrect, List<String> falseIncorrect,
      List<String> noSupport) {

    /** @return proporción de casos con el nivel esperado */
    double agreement() {
      return total == 0 ? 0 : (double) agreed / total;
    }
  }

  /** Resultado de un set en un escenario, en total, por idioma y por tipo de respuesta. */
  record Metrics(String set, Scenario scenario, Tally overall, Map<Language, Tally> byLanguage,
      Map<Kind, Tally> byKind) { }

  /** Una fila de la línea de base: lo que logró el léxico en un set y un escenario. */
  record BaselineEntry(
      String set,
      String scenario,
      int total,
      int agreed,
      @JsonProperty("false_correct") int falseCorrect,
      @JsonProperty("false_incorrect") int falseIncorrect,
      @JsonProperty("no_support") int noSupport) { }

  /** La línea de base guardada en el acervo. */
  record Baseline(String note, List<BaselineEntry> entries) { }

  /** Lo que sugiere producción para una respuesta. Arma los términos con el enunciado, como
   * {@code OpenAnswerCorrectionService} con {@code statement-terms-first} en {@code true}.
   * @param question pregunta
   * @param answer respuesta del alumno
   * @param scenario con o sin respuesta modelo
   * @return la sugerencia */
  static Suggested suggest(Question question, String answer, Scenario scenario) {
    return suggest(question, answer, scenario, RULES);
  }

  /** @param question pregunta
   * @param answer respuesta del alumno
   * @param scenario con o sin respuesta modelo
   * @param rules reglas de los términos clave, para comparar una variante con producción
   * @return la sugerencia */
  static Suggested suggest(Question question, String answer, Scenario scenario, KeyTermsRules rules) {
    return suggest(question, answer, scenario, rules, DETECT_LANGUAGE);
  }

  /** Como producción: con detección, la pregunta y la respuesta se leen cada una en su idioma
   * ({@code OpenAnswerCorrectionService}); sin ella, todo en español.
   * @param question pregunta
   * @param answer respuesta del alumno
   * @param scenario con o sin respuesta modelo
   * @param rules reglas de los términos clave
   * @param detectLanguage si se detecta el idioma
   * @return la sugerencia */
  static Suggested suggest(Question question, String answer, Scenario scenario, KeyTermsRules rules,
      boolean detectLanguage) {
    return suggest(question, answer, scenario, rules, detectLanguage, STEMMER);
  }

  /** @param question pregunta
   * @param answer respuesta del alumno
   * @param scenario con o sin respuesta modelo
   * @param rules reglas de los términos clave
   * @param detectLanguage si se detecta el idioma
   * @param stemmer raíz de cada término cuando se detecta el idioma
   * @return la sugerencia */
  static Suggested suggest(Question question, String answer, Scenario scenario, KeyTermsRules rules,
      boolean detectLanguage, TermStemmer stemmer) {
    return suggest(question, answer, scenario, rules, detectLanguage, stemmer, NEGATION, TERM_WEIGHTS);
  }

  /** Con la negación y el peso, como {@code OpenAnswerCorrectionService}.
   * @param question pregunta
   * @param answer respuesta del alumno
   * @param scenario con o sin respuesta modelo
   * @param rules reglas de los términos clave
   * @param detectLanguage si se detecta el idioma
   * @param stemmer raíz de cada término cuando se detecta el idioma
   * @param negation si un término negado deja de contar
   * @param termWeights si los términos pesan por su rareza
   * @return la sugerencia */
  static Suggested suggest(Question question, String answer, Scenario scenario, KeyTermsRules rules,
      boolean detectLanguage, TermStemmer stemmer, boolean negation, boolean termWeights) {
    return suggest(question, answer, scenario, rules, detectLanguage, stemmer, negation, termWeights,
        LENGTH_ADJUSTED);
  }

  /** Igual, eligiendo si los umbrales bajan con el largo de la respuesta modelo (registro 2026-11-19).
   * @param question pregunta
   * @param answer respuesta del alumno
   * @param scenario con o sin respuesta modelo
   * @param rules reglas de los términos clave
   * @param detectLanguage si se detecta el idioma
   * @param stemmer raíz de cada término cuando se detecta el idioma
   * @param negation si un término negado deja de contar
   * @param termWeights si los términos pesan por su rareza
   * @param lengthAdjusted si los umbrales bajan con el largo de la respuesta modelo
   * @return la sugerencia */

  static Suggested suggest(Question question, String answer, Scenario scenario, KeyTermsRules rules,
      boolean detectLanguage, TermStemmer stemmer, boolean negation, boolean termWeights,
      boolean lengthAdjusted) {
    String reference = scenario == Scenario.WITH_REFERENCE ? question.referenceAnswer() : null;
    TermAnalyzer questionTerms = TermAnalyzer.SPANISH;
    TermAnalyzer answerTerms = TermAnalyzer.SPANISH;
    if (detectLanguage) {
      TermLanguage language = LanguageDetector.forQuestion(question.statement(), reference,
          question.references());
      questionTerms = new TermAnalyzer(language, stemmer);
      answerTerms = new TermAnalyzer(LanguageDetector.forAnswer(answer, language), stemmer);
    }
    // Como producción, el enunciado condicional va con el stemmer.
    KeyTermsRules active = detectLanguage && stemmer != TermStemmer.IDENTITY ? rules
        : new KeyTermsRules(rules.maxFragmentTerms(), rules.materialTermsWithReference(),
            rules.statementTermsFirst(), rules.excludeStatementTerms(), false, rules.unlimitedReferenceTerms());
    List<String> terms = KeyTerms.of(question.references(), reference, question.statement(), active,
        questionTerms);
    Set<String> conditional = KeyTerms.statementTermsOf(terms, question.statement(), active, questionTerms);
    CoverageRules coverage = CoverageRules.of(negation, termWeights, reference, question.references(), terms,
        questionTerms).withStatementTerms(conditional);
    // Como producción: con respuesta modelo, los umbrales bajan si tiene muchos términos.
    CoverageTolerance tolerance = lengthAdjusted && reference != null
        ? TOLERANCE.forTermCount(terms.size() - conditional.size(), LONG_REFERENCE_TERMS, MIN_LENGTH_FACTOR)
        : TOLERANCE;
    return levelOf(CoverageCorrector.correct(answer, terms, tolerance, answerTerms, coverage));
  }

  /** Lo que sugiere producción con los términos que dejó el docente (registro 2026-11-19): reemplazan a los
   * automáticos, con sus sinónimos y los umbrales de la pregunta tal cual.
   * @param question pregunta
   * @param answer respuesta del alumno
   * @param keyTerms términos del docente
   * @return la sugerencia */
  static Suggested suggestWithTeacherTerms(Question question, String answer, List<TeacherKeyTerm> keyTerms) {
    TermLanguage language = LanguageDetector.forQuestion(question.statement(), question.referenceAnswer(),
        question.references());
    TermAnalyzer questionTerms = new TermAnalyzer(language, STEMMER);
    TermAnalyzer answerTerms = new TermAnalyzer(LanguageDetector.forAnswer(answer, language), STEMMER);
    KeyTerms.TeacherTerms teacher = KeyTerms.ofTeacher(keyTerms, questionTerms);
    CoverageRules coverage = CoverageRules.of(NEGATION, false, question.referenceAnswer(), question.references(),
        teacher.keys(), questionTerms).withAlternatives(teacher.alternatives());
    return levelOf(CoverageCorrector.correct(answer, teacher.keys(), TOLERANCE, answerTerms, coverage));
  }

  private static Suggested levelOf(CorrectionVerdict verdict) {
    return switch (verdict.reason()) {
      case FULL_COVERAGE -> Suggested.CORRECT;
      case PARTIAL_COVERAGE -> Suggested.PARTIAL;
      case NO_COVERAGE -> Suggested.INCORRECT;
      case NO_SUPPORT -> Suggested.NO_SUPPORT;
      default -> throw new IllegalStateException("La cobertura no da " + verdict.reason());
    };
  }

  /** Términos clave que arma producción solo con el material, como los ve el docente.
   * @param question pregunta, con el material en sus referencias
   * @return los términos, con la forma en que aparecen en el material */
  static List<String> keyTerms(Question question) {
    TermLanguage language = LanguageDetector.forQuestion(question.statement(), null,
        question.references());
    TermAnalyzer questionTerms = new TermAnalyzer(language, STEMMER);
    List<String> terms = KeyTerms.of(question.references(), null, question.statement(), RULES,
        questionTerms);
    Map<String, String> surface = questionTerms.surfaceForms(question.references());
    return terms.stream().map(term -> surface.getOrDefault(term, term)).toList();
  }

  /** @param questions preguntas por id
   * @param cases casos del set
   * @param set nombre del set
   * @param scenario con o sin respuesta modelo
   * @return las cuentas del set */
  static Metrics measure(Map<String, Question> questions, List<Case> cases, String set, Scenario scenario) {
    return measure(questions, cases, set, scenario, DETECT_LANGUAGE, STEMMER);
  }

  /** @param questions preguntas por id
   * @param cases casos del set
   * @param set nombre del set
   * @param scenario con o sin respuesta modelo
   * @param detectLanguage si se detecta el idioma
   * @param stemmer raíz de cada término cuando se detecta el idioma
   * @return las cuentas del set */
  static Metrics measure(Map<String, Question> questions, List<Case> cases, String set, Scenario scenario,
      boolean detectLanguage, TermStemmer stemmer) {
    Counter overall = new Counter();
    Map<Language, Counter> byLanguage = new EnumMap<>(Language.class);
    Map<Kind, Counter> byKind = new EnumMap<>(Kind.class);
    for (Case c : cases) {
      Question question = questions.get(c.question());
      Suggested suggested = suggest(question, c.answer(), scenario, RULES, detectLanguage, stemmer);
      overall.add(c, suggested);
      byLanguage.computeIfAbsent(question.language(), k -> new Counter()).add(c, suggested);
      byKind.computeIfAbsent(c.kind(), k -> new Counter()).add(c, suggested);
    }
    Map<Language, Tally> languages = new EnumMap<>(Language.class);
    byLanguage.forEach((language, counter) -> languages.put(language, counter.tally()));
    Map<Kind, Tally> kinds = new EnumMap<>(Kind.class);
    byKind.forEach((kind, counter) -> kinds.put(kind, counter.tally()));
    return new Metrics(set, scenario, overall.tally(), languages, kinds);
  }

  /** @param metrics resultado de un set y un escenario
   * @return la fila de la línea de base con esos números */
  static BaselineEntry entryOf(Metrics metrics) {
    Tally t = metrics.overall();
    return new BaselineEntry(metrics.set(), metrics.scenario().key(), t.total(), t.agreed(),
        t.falseCorrect().size(), t.falseIncorrect().size(), t.noSupport().size());
  }

  /** Lo que empeoró respecto de la línea de base. Bajar el acuerdo o aprobar más incorrectas frena el PR;
   * otro total quiere decir que cambió el set y hay que regenerar la línea de base.
   * @param metrics resultado actual
   * @param baseline fila guardada para el mismo set y escenario, o null si no hay
   * @return los motivos; vacío si no empeoró */
  static List<String> regressions(Metrics metrics, BaselineEntry baseline) {
    String where = metrics.set() + "/" + metrics.scenario().key();
    List<String> found = new ArrayList<>();
    if (baseline == null) {
      found.add(where + ": no está en la línea de base");
      return found;
    }
    Tally t = metrics.overall();
    if (t.total() != baseline.total()) {
      found.add(where + ": el set tiene " + t.total() + " casos y la línea de base " + baseline.total()
          + "; regenerarla");
      return found;
    }
    if (t.agreed() < baseline.agreed()) {
      found.add(where + ": acuerdo " + t.agreed() + " < " + baseline.agreed());
    }
    if (t.falseCorrect().size() > baseline.falseCorrect()) {
      found.add(where + ": incorrectas sugeridas como correctas " + t.falseCorrect().size() + " > "
          + baseline.falseCorrect());
    }
    return found;
  }

  /** @param metrics resultados de cada set y escenario
   * @param baseline línea de base guardada
   * @return el informe en markdown */
  static String markdown(List<Metrics> metrics, Baseline baseline) {
    StringBuilder md = new StringBuilder("# Corrector sin IA — acervo léxico\n\n")
        .append("Umbrales ").append(String.format(Locale.ROOT, "accept %.2f, reject %.2f, distancia %d",
            TOLERANCE.acceptCoverage(), TOLERANCE.rejectCoverage(), TOLERANCE.maxEditDistance()))
        .append(", hasta ").append(MAX_FRAGMENT_TERMS).append(" términos del material.\n\n")
        .append("| Set | Escenario | Acuerdo | Línea de base | Incorrectas como correctas | ")
        .append("Correctas como incorrectas | Sin material |\n|---|---|---|---|---|---|---|\n");
    for (Metrics m : metrics) {
      Tally t = m.overall();
      BaselineEntry b = find(baseline, m);
      md.append("| ").append(m.set()).append(" | ").append(m.scenario().label()).append(" | ")
          .append(share(t.agreed(), t.total())).append(" | ")
          .append(b == null ? "—" : share(b.agreed(), b.total())).append(" | ")
          .append(t.falseCorrect().size()).append(" | ").append(t.falseIncorrect().size()).append(" | ")
          .append(t.noSupport().size()).append(" |\n");
    }
    for (Metrics m : metrics) {
      md.append("\n## ").append(m.set()).append(" — ").append(m.scenario().label()).append("\n\n")
          .append("| Idioma | Acuerdo |\n|---|---|\n");
      m.byLanguage().forEach((language, t) -> md.append("| ").append(language.name().toLowerCase(Locale.ROOT))
          .append(" | ").append(share(t.agreed(), t.total())).append(" |\n"));
      md.append("\n| Tipo | Acuerdo | Errores graves (correcta ↔ incorrecta) y sin material |\n|---|---|---|\n");
      m.byKind().forEach((kind, t) -> md.append("| `").append(kind.name().toLowerCase(Locale.ROOT)).append("` | ")
          .append(share(t.agreed(), t.total())).append(" | ").append(misses(t)).append(" |\n"));
    }
    return md.toString();
  }

  /** @param baseline línea de base
   * @param metrics resultado de un set y un escenario
   * @return su fila, o null si no está */
  static BaselineEntry find(Baseline baseline, Metrics metrics) {
    return baseline.entries().stream()
        .filter(e -> e.set().equals(metrics.set()) && e.scenario().equals(metrics.scenario().key()))
        .findFirst().orElse(null);
  }

  private static String misses(Tally t) {
    List<String> ids = new ArrayList<>(t.falseCorrect());
    ids.addAll(t.falseIncorrect());
    ids.addAll(t.noSupport());
    return ids.isEmpty() ? "—" : String.join(", ", ids);
  }

  private static String share(int part, int total) {
    return String.format(Locale.ROOT, "%d de %d (%.0f %%)", part, total, total == 0 ? 0 : 100.0 * part / total);
  }

  /** Acumula las cuentas de un grupo mientras se recorren los casos. */
  private static final class Counter {
    private int total;
    private int agreed;
    private final List<String> falseCorrect = new ArrayList<>();
    private final List<String> falseIncorrect = new ArrayList<>();
    private final List<String> noSupport = new ArrayList<>();

    void add(Case c, Suggested suggested) {
      total++;
      if (suggested == Suggested.NO_SUPPORT) {
        noSupport.add(c.id());
        return;
      }
      if (suggested.name().equals(c.expectedLevel().name())) {
        agreed++;
      }
      if (c.expectedLevel() == Level.INCORRECT && suggested == Suggested.CORRECT) {
        falseCorrect.add(c.id());
      }
      if (c.expectedLevel() == Level.CORRECT && suggested == Suggested.INCORRECT) {
        falseIncorrect.add(c.id());
      }
    }

    Tally tally() {
      return new Tally(total, agreed, List.copyOf(falseCorrect), List.copyOf(falseIncorrect),
          List.copyOf(noSupport));
    }
  }
}
