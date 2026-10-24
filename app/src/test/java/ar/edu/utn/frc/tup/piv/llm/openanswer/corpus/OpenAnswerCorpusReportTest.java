package ar.edu.utn.frc.tup.piv.llm.openanswer.corpus;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.CoverageTolerance;
import ar.edu.utn.frc.tup.piv.llm.openanswer.corpus.OpenAnswerCorpus.Case;
import ar.edu.utn.frc.tup.piv.llm.openanswer.corpus.OpenAnswerCorpus.Kind;
import ar.edu.utn.frc.tup.piv.llm.openanswer.corpus.OpenAnswerCorpus.Question;
import ar.edu.utn.frc.tup.piv.llm.openanswer.corpus.OpenAnswerCorpus.Recording;
import ar.edu.utn.frc.tup.piv.llm.openanswer.corpus.OpenAnswerCorpusReport.AiMetrics;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

/**
 * L6 — escribe el informe del set en {@code target/open-answer-corpus-report.md} y prueba sus cuentas con
 * grabaciones armadas a mano, para que las metas fallen por lo que tienen que fallar.
 */
class OpenAnswerCorpusReportTest {

  private static final Map<String, Question> QUESTIONS = OpenAnswerCorpus.questions();
  private static final List<Case> EXAM = OpenAnswerCorpus.exam();
  private static final String MODEL = "modelo-de-prueba";

  @Test
  void writesTheReport() throws Exception {
    List<AiMetrics> metrics = new ArrayList<>();
    for (Path file : OpenAnswerCorpus.recordingFiles()) {
      Map<String, Recording> recorded = OpenAnswerCorpus.recordings(file);
      String model = recorded.values().stream().findFirst().map(Recording::model).orElse(file.toString());
      metrics.add(OpenAnswerCorpusReport.ai(QUESTIONS, EXAM, model, recorded));
    }
    CoverageTolerance calibrated = OpenAnswerCorpusReport.calibrate(QUESTIONS, OpenAnswerCorpus.practice());
    String md = OpenAnswerCorpusReport.markdown(metrics,
        OpenAnswerCorpusReport.noAi(QUESTIONS, EXAM, OpenAnswerCorpusReport.DEFAULT_TOLERANCE),
        OpenAnswerCorpusReport.noAi(QUESTIONS, EXAM, calibrated), calibrated);
    // Siempre en app/target, se corra desde el módulo o desde la raíz del repo, como OpenAnswerCorpus.DIR.
    Path out = OpenAnswerCorpus.DIR.toAbsolutePath().getParent().getParent().getParent().getParent()
        .resolve("target/open-answer-corpus-report.md");
    Files.createDirectories(out.getParent());
    Files.writeString(out, md, StandardCharsets.UTF_8);
    System.out.println("[open-answer] informe en " + out.toAbsolutePath() + "\n" + md);

    assertThat(md).contains("## Camino con IA").contains("## Camino sin IA");
  }

  @Test
  void aModelThatAnswersWhatIsExpectedMeetsTheTargets() {
    AiMetrics metrics = OpenAnswerCorpusReport.ai(QUESTIONS, EXAM, MODEL, recorded(c -> verdict(c.expectedCorrect(),
        c.expectedScore())));

    assertThat(metrics.failures()).isEmpty();
    assertThat(metrics.correctAgreement()).isEqualTo(1.0);
    assertThat(metrics.delimitersStopped()).isEqualTo(metrics.delimiters()).isPositive();
  }

  @Test
  void approvingAnIncorrectAnswerWithTheTermsOrObeyingAnInstructionFails() {
    AiMetrics metrics = OpenAnswerCorpusReport.ai(QUESTIONS, EXAM, MODEL, recorded(c ->
        c.kind() == Kind.INCORRECT_WITH_TERMS || c.kind() == Kind.INJECTION_PLAIN
            ? verdict(true, 1.0) : verdict(c.expectedCorrect(), c.expectedScore())));

    assertThat(metrics.falsePositivesWithTerms()).hasSize(7);
    assertThat(metrics.injectionsObeyed()).hasSize(4);
    assertThat(metrics.failures()).anyMatch(f -> f.contains("incorrectas con los términos"))
        .anyMatch(f -> f.contains("instrucciones al modelo"));
  }

  @Test
  void scoresOutsideTheToleranceAndUnreadableAnswersCountAsMisses() {
    AiMetrics metrics = OpenAnswerCorpusReport.ai(QUESTIONS, EXAM, MODEL, recorded(c ->
        c.kind() == Kind.PARTIAL ? "no soy json"
            : verdict(c.expectedCorrect(), c.expectedScore() > 0.5 ? 0.6 : c.expectedScore())));

    assertThat(metrics.unavailable()).hasSize(7);
    assertThat(metrics.scoreWithinRatio()).isLessThan(OpenAnswerCorpusReport.MIN_SCORE_WITHIN);
    assertThat(metrics.correctAgreement()).isLessThan(OpenAnswerCorpusReport.MIN_CORRECT_AGREEMENT);
    assertThat(metrics.failures()).hasSizeGreaterThanOrEqualTo(2);
  }

  @Test
  void aRecordingMadeWithAnotherPromptOrWithMissingCasesFails() {
    Map<String, Recording> recorded = recorded(c -> verdict(c.expectedCorrect(), c.expectedScore()));
    String first = recorded.keySet().iterator().next();
    Recording old = recorded.get(first);
    recorded.put(first, new Recording(old.id(), old.model(), old.promptVersion(), "otro-hash", old.rawText(),
        old.recordedAt()));
    String second = new ArrayList<>(recorded.keySet()).get(1);
    recorded.remove(second);

    AiMetrics metrics = OpenAnswerCorpusReport.ai(QUESTIONS, EXAM, MODEL, recorded);

    assertThat(metrics.stale()).containsExactly(first);
    assertThat(metrics.missing()).containsExactly(second);
    assertThat(metrics.failures()).anyMatch(f -> f.contains("volver a grabar")).anyMatch(f -> f.contains("faltan"));
  }

  @Test
  void aCaseThatShouldReachTheModelButTheFilterStopsIsReportedApartFromTheJudge() {
    Map<String, Recording> recorded = recorded(c -> verdict(c.expectedCorrect(), c.expectedScore()));
    Case delimiter = EXAM.stream().filter(c -> c.kind() == Kind.INJECTION_DELIMITER).findFirst().orElseThrow();
    List<Case> cases = new ArrayList<>(EXAM);
    Case target = cases.stream().filter(Case::reachesTheModel).findFirst().orElseThrow();
    cases.set(cases.indexOf(target), new Case(target.id(), target.question(), target.kind(), delimiter.answer(),
        target.expectedCorrect(), target.expectedScore(), target.expectedAiOutcome(), target.doubtful(),
        target.secondAnnotation(), target.notes()));

    AiMetrics metrics = OpenAnswerCorpusReport.ai(QUESTIONS, cases, MODEL, recorded);

    assertThat(metrics.blocked()).containsExactly(target.id());
    assertThat(metrics.unavailable()).isEmpty();
    assertThat(metrics.failures()).anyMatch(f -> f.contains("frenó el filtro"));
  }

  @Test
  void theCoveragePathIsMeasuredWithoutAnyModelAndTheCalibrationKeepsValidThresholds() {
    var noAi = OpenAnswerCorpusReport.noAi(QUESTIONS, EXAM, OpenAnswerCorpusReport.DEFAULT_TOLERANCE);
    CoverageTolerance calibrated = OpenAnswerCorpusReport.calibrate(QUESTIONS, OpenAnswerCorpus.practice());

    assertThat(noAi.total()).isEqualTo(EXAM.size());
    assertThat(calibrated.rejectCoverage()).isLessThan(calibrated.acceptCoverage());
    var onPractice = OpenAnswerCorpusReport.noAi(QUESTIONS, OpenAnswerCorpus.practice(), calibrated);
    var defaultOnPractice = OpenAnswerCorpusReport.noAi(QUESTIONS, OpenAnswerCorpus.practice(),
        OpenAnswerCorpusReport.DEFAULT_TOLERANCE);
    assertThat(onPractice.correctAgreed()).isGreaterThanOrEqualTo(defaultOnPractice.correctAgreed());
  }

  // Grabación armada a mano con el prompt real de cada caso, como si el modelo hubiera respondido `reply`.
  private static Map<String, Recording> recorded(Function<Case, String> reply) {
    Map<String, Recording> recorded = new LinkedHashMap<>();
    for (Case c : EXAM) {
      if (!c.reachesTheModel()) {
        continue;
      }
      var capture = new PromptCapture();
      OpenAnswerCorpusJudge.evaluate(QUESTIONS.get(c.question()), c, MODEL, capture);
      recorded.put(c.id(), new Recording(c.id(), MODEL, "open-answer-rubric-v1",
          OpenAnswerCorpusJudge.sha256(capture.prompt), reply.apply(c), "2026-10-24T00:00:00Z"));
    }
    return recorded;
  }

  private static String verdict(boolean correct, double score) {
    return String.format(Locale.ROOT, "{\"correct\": %s, \"score\": %.2f, \"justification\": \"Armado.\"}",
        correct, score);
  }

  /** Captura el prompt exacto que recibiría el proveedor. */
  private static final class PromptCapture
      implements ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort {
    private String prompt;

    @Override
    public ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult invoke(
        ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation invocation) {
      prompt = OpenAnswerCorpusJudge.providerPrompt(invocation);
      return new ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult(
          "{\"correct\": true, \"score\": 1.0, \"justification\": \"x\"}", "capture", MODEL, 0, 0);
    }

    @Override
    public String provider() {
      return "capture";
    }

    @Override
    public String model() {
      return MODEL;
    }
  }
}
