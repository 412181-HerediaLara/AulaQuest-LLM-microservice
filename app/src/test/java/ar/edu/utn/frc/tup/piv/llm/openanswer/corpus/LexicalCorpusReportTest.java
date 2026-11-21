package ar.edu.utn.frc.tup.piv.llm.openanswer.corpus;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.TermStemmer;
import ar.edu.utn.frc.tup.piv.llm.openanswer.corpus.LexicalCorpus.Case;
import ar.edu.utn.frc.tup.piv.llm.openanswer.corpus.LexicalCorpus.Kind;
import ar.edu.utn.frc.tup.piv.llm.openanswer.corpus.LexicalCorpus.Language;
import ar.edu.utn.frc.tup.piv.llm.openanswer.corpus.LexicalCorpus.Level;
import ar.edu.utn.frc.tup.piv.llm.openanswer.corpus.LexicalCorpus.Question;
import ar.edu.utn.frc.tup.piv.llm.openanswer.corpus.LexicalCorpusReport.Baseline;
import ar.edu.utn.frc.tup.piv.llm.openanswer.corpus.LexicalCorpusReport.BaselineEntry;
import ar.edu.utn.frc.tup.piv.llm.openanswer.corpus.LexicalCorpusReport.Metrics;
import ar.edu.utn.frc.tup.piv.llm.openanswer.corpus.LexicalCorpusReport.Scenario;
import ar.edu.utn.frc.tup.piv.llm.openanswer.corpus.LexicalCorpusReport.Suggested;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * Escribe el informe del acervo léxico en {@code target/open-answer-lexical-report.md}, frena un cambio que
 * empeore el camino sin IA respecto de la línea de base y prueba las cuentas con casos armados a mano.
 */
class LexicalCorpusReportTest {

  private static final Map<String, Question> QUESTIONS = LexicalCorpus.questions();

  private static final String SAMPLE_ANSWER =
      "Una pila es una estructura LIFO: el último elemento en entrar es el primero en salir.";

  // El material repite la respuesta modelo: así sus términos no diluyen la cobertura de la copia.
  private static final Question SAMPLE = new Question("lx99-es", "practice", "muestra", Language.ES,
      "¿Qué es una pila?", List.of(SAMPLE_ANSWER), SAMPLE_ANSWER);

  private static List<Metrics> current() {
    List<Metrics> metrics = new ArrayList<>();
    for (Scenario scenario : Scenario.values()) {
      metrics.add(LexicalCorpusReport.measure(QUESTIONS, LexicalCorpus.practice(), "practice", scenario));
    }
    for (Scenario scenario : Scenario.values()) {
      metrics.add(LexicalCorpusReport.measure(QUESTIONS, LexicalCorpus.exam(), "exam", scenario));
    }
    return metrics;
  }

  private static Baseline saved() throws Exception {
    return OpenAnswerCorpus.JSON.readValue(LexicalCorpus.DIR.resolve(LexicalCorpus.BASELINE).toFile(),
        Baseline.class);
  }

  @Test
  void writesTheReportAndTheBaselineOfToday() throws Exception {
    List<Metrics> metrics = current();
    String md = LexicalCorpusReport.markdown(metrics, saved());
    // Siempre en app/target, se corra desde el módulo o desde la raíz del repo, como el informe del set.
    Path target = OpenAnswerCorpus.DIR.toAbsolutePath().getParent().getParent().getParent().getParent()
        .resolve("target");
    Files.createDirectories(target);
    Files.writeString(target.resolve("open-answer-lexical-report.md"), md, StandardCharsets.UTF_8);
    Baseline today = new Baseline(saved().note(), metrics.stream().map(LexicalCorpusReport::entryOf).toList());
    Files.writeString(target.resolve("open-answer-lexical-baseline.json"),
        OpenAnswerCorpus.JSON.copy().enable(SerializationFeature.INDENT_OUTPUT).writeValueAsString(today) + "\n",
        StandardCharsets.UTF_8);
    System.out.println("[open-answer] informe léxico en " + target.toAbsolutePath() + "\n" + md);

    assertThat(md).contains("Con respuesta modelo").contains("Solo material");
  }

  // Un cambio en el léxico que baja el acuerdo o aprueba más incorrectas tiene que verse en el PR. Si mejora,
  // se copia target/open-answer-lexical-baseline.json sobre lexical/baseline.json en el mismo PR.
  @Test
  void theLexicalPathDoesNotGetWorseThanTheBaseline() throws Exception {
    Baseline baseline = saved();
    List<String> regressions = new ArrayList<>();
    for (Metrics metrics : current()) {
      regressions.addAll(LexicalCorpusReport.regressions(metrics, LexicalCorpusReport.find(baseline, metrics)));
    }

    assertThat(regressions).as("el léxico empeoró respecto de lexical/baseline.json").isEmpty();
  }

  // El informe tiene que medir lo que corre en producción: si cambia un valor por defecto del corrector
  // en application.yml y no acá, la línea de base mediría otra cosa.
  @Test
  void theReportUsesTheDefaultsOfApplicationYml() throws Exception {
    Map<String, Object> openAnswer = section(applicationYml(), "llm", "open-answer");
    Map<String, Object> keyTerms = section(openAnswer, "key-terms");
    Map<String, Object> material = section(openAnswer, "material");
    var tolerance = LexicalCorpusReport.TOLERANCE;
    var rules = LexicalCorpusReport.RULES;

    assertThat(Double.parseDouble(defaultOf(openAnswer, "accept-coverage"))).isEqualTo(tolerance.acceptCoverage());
    assertThat(Double.parseDouble(defaultOf(openAnswer, "reject-coverage"))).isEqualTo(tolerance.rejectCoverage());
    assertThat(Integer.parseInt(defaultOf(openAnswer, "max-edit-distance"))).isEqualTo(tolerance.maxEditDistance());
    assertThat(Integer.parseInt(defaultOf(openAnswer, "max-fragment-terms"))).isEqualTo(rules.maxFragmentTerms());
    assertThat(Integer.parseInt(defaultOf(keyTerms, "material-terms-with-reference")))
        .isEqualTo(rules.materialTermsWithReference());
    assertThat(Boolean.parseBoolean(defaultOf(keyTerms, "exclude-statement-terms")))
        .isEqualTo(rules.excludeStatementTerms());
    assertThat(Boolean.parseBoolean(defaultOf(keyTerms, "statement-terms-when-covered")))
        .isEqualTo(rules.statementTermsWhenCovered());
    assertThat(Boolean.parseBoolean(defaultOf(material, "statement-terms-first")))
        .isEqualTo(rules.statementTermsFirst());
    assertThat(Boolean.parseBoolean(defaultOf(section(openAnswer, "language"), "detect")))
        .isEqualTo(LexicalCorpusReport.DETECT_LANGUAGE);
    Map<String, Object> coverage = section(openAnswer, "coverage");
    assertThat(Boolean.parseBoolean(defaultOf(coverage, "negation"))).isEqualTo(LexicalCorpusReport.NEGATION);
    assertThat(Boolean.parseBoolean(defaultOf(coverage, "term-weights")))
        .isEqualTo(LexicalCorpusReport.TERM_WEIGHTS);
    assertThat(Boolean.parseBoolean(defaultOf(keyTerms, "unlimited-reference-terms")))
        .isEqualTo(rules.unlimitedReferenceTerms());
    assertThat(Boolean.parseBoolean(defaultOf(coverage, "length-adjusted")))
        .isEqualTo(LexicalCorpusReport.LENGTH_ADJUSTED);
    assertThat(Integer.parseInt(defaultOf(coverage, "long-reference-terms")))
        .isEqualTo(LexicalCorpusReport.LONG_REFERENCE_TERMS);
    assertThat(Double.parseDouble(defaultOf(coverage, "min-length-factor")))
        .isEqualTo(LexicalCorpusReport.MIN_LENGTH_FACTOR);
  }

  // La negación y el peso (registro 2026-11-08) se pueden encender por separado o juntos: en ninguna
  // combinación una respuesta incorrecta sale correcta, en ningún set ni escenario.
  @Test
  void theNegationAndTheWeightsNeverApproveAnIncorrectAnswer() {
    Map<String, Question> questions = LexicalCorpus.questions();
    List<Case> incorrect = new ArrayList<>(LexicalCorpus.practice());
    incorrect.addAll(LexicalCorpus.exam());
    incorrect.removeIf(c -> c.expectedLevel() != Level.INCORRECT);
    for (Case c : incorrect) {
      for (Scenario scenario : Scenario.values()) {
        for (boolean[] flags : new boolean[][] {{true, false}, {false, true}, {true, true}}) {
          assertThat(LexicalCorpusReport.suggest(questions.get(c.question()), c.answer(), scenario,
              LexicalCorpusReport.RULES, true, LexicalCorpusReport.STEMMER, flags[0], flags[1]))
              .as(c.id() + " " + scenario + " negación " + flags[0] + " peso " + flags[1])
              .isNotEqualTo(Suggested.CORRECT);
        }
      }
    }
  }

  // Con la negación, la respuesta negada deja de quedar parcial y la que niega lo mismo que la respuesta
  // modelo sigue saliendo correcta.
  @Test
  void aNegatedAnswerIsNotCoveredButOneThatNegatesLikeTheModelAnswerIs() {
    Question rest = new Question("lx97-es", "practice", "muestra", Language.ES,
        "¿Qué significa que una API REST sea sin estado?", List.of(),
        "El servidor no guarda el estado de la sesión: cada petición trae el token.");

    assertThat(LexicalCorpusReport.suggest(rest,
        "El servidor no guarda el estado de la sesión y cada petición trae el token.", Scenario.WITH_REFERENCE))
        .isEqualTo(Suggested.CORRECT);
    assertThat(LexicalCorpusReport.suggest(rest,
        "El servidor guarda el estado de la sesión y la petición no trae el token.", Scenario.WITH_REFERENCE))
        .isEqualTo(Suggested.PARTIAL);
  }

  // Detectar el idioma (registro 2026-11-07) está apagado por defecto, pero se puede encender: aun así,
  // con el stemmer de producción, ninguna respuesta incorrecta tiene que salir correcta, en ningún set ni
  // escenario. La detección sola, sin stemmer, corrige el español igual que antes.
  @Test
  void detectingTheLanguageNeverApprovesAnIncorrectAnswerAndKeepsSpanishAsItWas() {
    Map<String, Question> questions = LexicalCorpus.questions();
    List<Case> all = new ArrayList<>(LexicalCorpus.practice());
    all.addAll(LexicalCorpus.exam());
    for (Case c : all) {
      Question question = questions.get(c.question());
      for (Scenario scenario : Scenario.values()) {
        Suggested detected = LexicalCorpusReport.suggest(question, c.answer(), scenario,
            LexicalCorpusReport.RULES, true);
        if (c.expectedLevel() == Level.INCORRECT) {
          assertThat(detected).as(c.id() + " " + scenario).isNotEqualTo(Suggested.CORRECT);
        }
        if (question.language() == Language.ES) {
          assertThat(LexicalCorpusReport.suggest(question, c.answer(), scenario, LexicalCorpusReport.RULES,
              true, TermStemmer.IDENTITY)).as(c.id() + " " + scenario).isEqualTo(
              LexicalCorpusReport.suggest(question, c.answer(), scenario, LexicalCorpusReport.RULES, false));
        }
      }
    }
  }

  @Test
  void theModelAnswerItselfIsCorrectAndAnUnrelatedAnswerIsNot() {
    assertThat(LexicalCorpusReport.suggest(SAMPLE, SAMPLE.referenceAnswer(), Scenario.WITH_REFERENCE))
        .isEqualTo(Suggested.CORRECT);
    assertThat(LexicalCorpusReport.suggest(SAMPLE, "Docker empaqueta aplicaciones en contenedores livianos.",
        Scenario.WITH_REFERENCE)).isEqualTo(Suggested.INCORRECT);
  }

  @Test
  void falseCorrectAndFalseIncorrectAreCountedApart() {
    List<Case> cases = List.of(
        new Case("x-001", SAMPLE.id(), Kind.INCORRECT_NEGATED, SAMPLE.referenceAnswer(), Level.INCORRECT, "n"),
        new Case("x-002", SAMPLE.id(), Kind.CORRECT_PARAPHRASE,
            "Docker empaqueta aplicaciones en contenedores livianos.", Level.CORRECT, "n"),
        new Case("x-003", SAMPLE.id(), Kind.CORRECT_COMPLETE, SAMPLE.referenceAnswer() + " Se usa mucho.",
            Level.CORRECT, "n"));

    Metrics metrics = LexicalCorpusReport.measure(Map.of(SAMPLE.id(), SAMPLE), cases, "muestra",
        Scenario.WITH_REFERENCE);

    assertThat(metrics.overall().agreed()).isEqualTo(1);
    assertThat(metrics.overall().falseCorrect()).containsExactly("x-001");
    assertThat(metrics.overall().falseIncorrect()).containsExactly("x-002");
    assertThat(metrics.byKind()).containsKeys(Kind.INCORRECT_NEGATED, Kind.CORRECT_PARAPHRASE);
  }

  @Test
  void withoutMaterialAndWithoutModelAnswerThereIsNoSupport() {
    Question empty = new Question("lx98-es", "practice", "vacia", Language.ES, "¿Qué es una pila?", List.of(),
        "Una pila es LIFO.");
    Case c = new Case("x-004", empty.id(), Kind.CORRECT_COMPLETE, "Una pila es LIFO y se apila.", Level.CORRECT,
        "n");

    Metrics metrics = LexicalCorpusReport.measure(Map.of(empty.id(), empty), List.of(c), "muestra",
        Scenario.MATERIAL_ONLY);

    assertThat(metrics.overall().noSupport()).containsExactly("x-004");
    assertThat(metrics.overall().agreed()).isZero();
  }

  @Test
  void aLowerAgreementMoreFalseCorrectsOrAnotherSizeAreRegressions() {
    Metrics metrics = LexicalCorpusReport.measure(Map.of(SAMPLE.id(), SAMPLE), List.of(
        new Case("x-005", SAMPLE.id(), Kind.INCORRECT_NEGATED, SAMPLE.referenceAnswer(), Level.INCORRECT, "n")),
        "muestra", Scenario.WITH_REFERENCE);

    assertThat(LexicalCorpusReport.regressions(metrics, new BaselineEntry("muestra", "with_reference", 1, 1, 0, 0,
        0))).hasSize(2);
    assertThat(LexicalCorpusReport.regressions(metrics, new BaselineEntry("muestra", "with_reference", 2, 0, 1, 0,
        0))).singleElement().asString().contains("regenerarla");
    assertThat(LexicalCorpusReport.regressions(metrics, new BaselineEntry("muestra", "with_reference", 1, 0, 1, 0,
        0))).isEmpty();
    assertThat(LexicalCorpusReport.regressions(metrics, null)).singleElement().asString()
        .contains("no está en la línea de base");
  }

  private static Map<String, Object> applicationYml() throws Exception {
    // Por classpath: no depende del directorio de trabajo de Surefire.
    try (var in = LexicalCorpusReportTest.class.getResourceAsStream("/application.yml")) {
      assertThat(in).as("application.yml en el classpath").isNotNull();
      return new Yaml(new SafeConstructor(new LoaderOptions())).load(in);
    }
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> section(Map<String, Object> parent, String... keys) {
    Map<String, Object> current = parent;
    for (String key : keys) {
      current = (Map<String, Object>) current.get(key);
      assertThat(current).as(key).isNotNull();
    }
    return current;
  }

  // "${VARIABLE:valor}" -> "valor"
  private static String defaultOf(Map<String, Object> section, String key) {
    String raw = String.valueOf(section.get(key));
    assertThat(raw).as(key).startsWith("${").endsWith("}").contains(":");
    return raw.substring(raw.indexOf(':') + 1, raw.length() - 1);
  }
}
