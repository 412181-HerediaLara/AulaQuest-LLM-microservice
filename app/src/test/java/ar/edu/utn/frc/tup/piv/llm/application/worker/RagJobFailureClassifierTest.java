package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.TranscriptBlockedException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TranscriptNotFoundException;
import org.junit.jupiter.api.Test;

class RagJobFailureClassifierTest {
  private final RagJobFailureClassifier classifier = new RagJobFailureClassifier();

  @Test
  void aBlockedTranscriptIsTransientAndReportsItsCode() {
    TranscriptBlockedException failure = new TranscriptBlockedException("track vacío");

    assertThat(classifier.isTransient(failure)).isTrue();
    assertThat(classifier.lastErrorCode(failure))
        .isEqualTo(RagIngestionJobWorker.TRANSCRIPT_BLOCKED);
    assertThat(RagJobFailureClassifier.stableDetails(failure))
        .isEqualTo(RagIngestionJobWorker.TRANSCRIPT_BLOCKED);
  }

  @Test
  void aMissingTranscriptIsPermanent() {
    TranscriptNotFoundException failure = new TranscriptNotFoundException("http://v");

    assertThat(classifier.isTransient(failure)).isFalse();
    assertThat(classifier.lastErrorCode(failure))
        .isEqualTo(RagIngestionJobWorker.TRANSCRIPT_UNAVAILABLE);
  }

  @Test
  void anExhaustedBlockedTranscriptKeepsItsCode() {
    assertThat(RagJobFailureClassifier.exhaustedDetails(new TranscriptBlockedException("x")))
        .isEqualTo(RagIngestionJobWorker.TRANSCRIPT_BLOCKED);
  }

  @Test
  void isTranscriptBlockedWalksTheCauseChain() {
    RuntimeException wrapped =
        new RuntimeException("outer", new TranscriptBlockedException("track vacío"));

    assertThat(RagJobFailureClassifier.isTranscriptBlocked(wrapped)).isTrue();
    assertThat(
            RagJobFailureClassifier.isTranscriptBlocked(new TranscriptNotFoundException("http://v")))
        .isFalse();
  }
}
