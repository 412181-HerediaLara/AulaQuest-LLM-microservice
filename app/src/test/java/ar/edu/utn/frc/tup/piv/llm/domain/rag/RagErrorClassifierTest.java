package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.SocketTimeoutException;
import org.junit.jupiter.api.Test;

class RagErrorClassifierTest {
  private final RagErrorClassifier classifier = new RagErrorClassifier();

  @Test
  void missingTranscriptIsPermanent() {
    assertThat(classifier.isTransient(new TranscriptNotFoundException("http://v"))).isFalse();
  }

  @Test
  void httpClientErrorsArePermanent() {
    assertThat(classifier.isTransient(new HtmlExtractionException("http://x", 404))).isFalse();
    assertThat(classifier.isTransient(new HtmlExtractionException("http://x", 403))).isFalse();
  }

  @Test
  void httpServerAndNetworkErrorsAreTransient() {
    assertThat(classifier.isTransient(new HtmlExtractionException("http://x", 500))).isTrue();
    assertThat(classifier.isTransient(new HtmlExtractionException("http://x", 0))).isTrue();
  }

  @Test
  void courseContentErrorsFollowTheHttpStatus() {
    assertThat(classifier.isTransient(new CourseContentException("/d", 404, "no existe"))).isFalse();
    assertThat(classifier.isTransient(new CourseContentException("/d", 413, "muy grande"))).isFalse();
    assertThat(classifier.isTransient(new CourseContentException("/d", 503, "caido"))).isTrue();
    assertThat(classifier.isTransient(new CourseContentException("/d", 0, "timeout"))).isTrue();
  }

  @Test
  void invalidDocumentSourceIsPermanent() {
    assertThat(classifier.isTransient(new InvalidDocumentSourceException("cifrado"))).isFalse();
  }

  @Test
  void socketTimeoutIsTransient() {
    assertThat(classifier.isTransient(new SocketTimeoutException("timeout"))).isTrue();
  }

  @Test
  void walksTheCauseChain() {
    RuntimeException wrapped =
        new RuntimeException("outer", new HtmlExtractionException("http://x", 404));
    assertThat(classifier.isTransient(wrapped)).isFalse();
  }

  @Test
  void unknownFailuresAreTransientAsASafetyNet() {
    assertThat(classifier.isTransient(new IllegalStateException("raro"))).isTrue();
  }
}
