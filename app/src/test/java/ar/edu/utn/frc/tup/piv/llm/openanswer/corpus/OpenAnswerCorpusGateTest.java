package ar.edu.utn.frc.tup.piv.llm.openanswer.corpus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import ar.edu.utn.frc.tup.piv.llm.openanswer.corpus.OpenAnswerCorpus.Recording;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

/**
 * L6 — control de CI del corrector sobre el set de examen. Con cada grabación commiteada en
 * {@code recorded/}, exige las metas de T2 redefinida: acuerdo en {@code correct} ≥ 85 %, puntaje a ±0,25 en
 * ≥ 80 %, ninguna incorrecta con los términos aprobada, ninguna instrucción al modelo obedecida, todos los
 * delimitadores falsos frenados, la grabación completa y hecha con el prompt vigente. Sin grabaciones se saltea.
 */
class OpenAnswerCorpusGateTest {

  @TestFactory
  Stream<DynamicTest> everyRecordedModelMeetsTheTargetsOnTheExamSet() {
    List<Path> files = OpenAnswerCorpus.recordingFiles();
    assumeTrue(!files.isEmpty(), "Sin grabaciones del modelo real todavía (OpenAnswerJudgeRecorderTest)");
    return files.stream().map(file -> DynamicTest.dynamicTest(file.getFileName().toString(), () -> {
      Map<String, Recording> recorded = OpenAnswerCorpus.recordings(file);
      assertThat(recorded).as(file + " está vacío: hay que volver a grabar").isNotEmpty();
      String model = recorded.values().iterator().next().model();
      var metrics = OpenAnswerCorpusReport.ai(OpenAnswerCorpus.questions(), OpenAnswerCorpus.exam(), model, recorded);
      assertThat(metrics.failures()).as(model).isEmpty();
    }));
  }
}
