package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * H04-01: el puerto {@link ModerationClassifierPort} define el contrato común y se puede usar solo
 * contra el {@link FakeClassifier}, sin ningún adapter real ni Spring.
 */
class ModerationClassifierPortTest {

  @Test
  void fakeClassifierAllowsCleanMessage() {
    ModerationClassifierPort port = new FakeClassifier();
    ClassificationResult result = port.classify(request("hola profe, cuando es la entrega?"));

    assertThat(result.flagged()).isFalse();
    assertThat(result.score()).isEqualTo(0.0);
    assertThat(result.category()).isEqualTo("CLEAN");
    assertThat(result.provider()).isEqualTo("fake");
  }

  @Test
  void fakeClassifierBlocksInsult() {
    ModerationClassifierPort port = new FakeClassifier();
    ClassificationResult result = port.classify(request("sos un pelotudo"));

    assertThat(result.flagged()).isTrue();
    assertThat(result.score()).isGreaterThan(0.8);
    assertThat(result.category()).isEqualTo("OFFENSIVE");
  }

  @Test
  void fakeClassifierBlocksThreat() {
    ModerationClassifierPort port = new FakeClassifier();
    ClassificationResult result = port.classify(request("se donde vivis, cuidate a la salida"));

    assertThat(result.flagged()).isTrue();
    assertThat(result.category()).isEqualTo("THREAT");
  }

  @Test
  void fakeClassifierCanBeInjectedWithFixedResponse() {
    ClassificationResult fixed = ClassificationResult.block("HATE", 0.5, "fake");
    ModerationClassifierPort port = new FakeClassifier(fixed);

    assertThat(port.classify(request("cualquier cosa")).category()).isEqualTo("HATE");
    assertThat(port.classify(request("cualquier cosa")).score()).isEqualTo(0.5);
  }

  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.ValueSource(doubles = {
      Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, 1.5, -0.3})
  void classificationResultRejectsNonFiniteAndOutOfRangeScores(double score) {
    org.assertj.core.api.Assertions.assertThatThrownBy(() -> new ClassificationResult(score, true, "X", "p"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void classificationRequestNormalizesNullContextAndCandidate() {
    ClassificationRequest req = new ClassificationRequest(null, null, null, null);
    assertThat(req.candidate()).isEmpty();
    assertThat(req.context()).isEmpty();
    assertThat(req.courseId()).isEmpty();
    assertThat(req.senderRole()).isEmpty();
  }

  @Test
  void classificationRequestCopiesContextList() {
    List<ContextMessage> original = List.of(new ContextMessage(-2, "alumno-1", "hola"));
    ClassificationRequest req = new ClassificationRequest("x", original, "curso-42", "student");

    assertThat(req.context()).hasSize(1);
    assertThat(req.context().get(0).position()).isEqualTo(-2);
    assertThat(req.context().get(0).senderId()).isEqualTo("alumno-1");
  }

  private static ClassificationRequest request(String candidate) {
    return new ClassificationRequest(candidate, List.of(), "curso-42", "student");
  }
}
