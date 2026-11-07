package ar.edu.utn.frc.tup.piv.llm.openanswer.corpus;

import static org.assertj.core.api.Assertions.assertThat;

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
}
