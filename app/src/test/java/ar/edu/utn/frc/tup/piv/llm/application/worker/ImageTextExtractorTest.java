package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.IngestionQualityBelowThresholdException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialRejectionException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.OcrPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.OcrTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagJobState;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ImageTextExtractorTest {

  private final OcrPort ocr = mock(OcrPort.class);
  private final ImageTextExtractor extractor = new ImageTextExtractor(ocr, Duration.ofSeconds(30));

  @Test
  void rejectsAnImageWhenOcrIsDisabled() {
    when(ocr.isEnabled()).thenReturn(false);

    assertThatThrownBy(() -> extractor.ensureAvailable())
        .isInstanceOf(MaterialRejectionException.class)
        .satisfies(
            failure ->
                assertThat(((MaterialRejectionException) failure).code())
                    .isEqualTo("UNSUPPORTED_MEDIA_TYPE"));
  }

  @Test
  void rejectsAnImageWhenOcrIsEnabledButUnavailable() {
    when(ocr.isEnabled()).thenReturn(true);
    when(ocr.available()).thenReturn(false);

    assertThatThrownBy(() -> extractor.ensureAvailable())
        .isInstanceOf(MaterialRejectionException.class)
        .satisfies(
            failure ->
                assertThat(((MaterialRejectionException) failure).code())
                    .isEqualTo("UNSUPPORTED_MEDIA_TYPE"));
  }

  @Test
  void acceptsAnImageWhenOcrIsAvailable() {
    when(ocr.isEnabled()).thenReturn(true);
    when(ocr.available()).thenReturn(true);

    extractor.ensureAvailable();
  }

  @Test
  void extractsTheTextOfAnImage() {
    when(ocr.recognizeImage(any(), any())).thenReturn(Optional.of("  Patrón  "));

    assertThat(extractor.extract(job(0), new byte[] {1}))
        .containsExactly(new ExtractedPage(1, "Patrón"));
  }

  @Test
  void anImageWithoutTextIsAQualityFailure() {
    when(ocr.recognizeImage(any(), any())).thenReturn(Optional.of("   "));

    assertThatThrownBy(() -> extractor.extract(job(0), new byte[] {1}))
        .isInstanceOfSatisfying(
            IngestionQualityBelowThresholdException.class,
            failure -> assertThat(failure.failedRules()).containsExactly(ImageTextExtractor.IMAGE_WITHOUT_TEXT));
  }

  @Test
  void aFirstOcrTimeoutIsRetried() {
    when(ocr.recognizeImage(any(), any())).thenThrow(new OcrTimeoutException("lento"));

    assertThatThrownBy(() -> extractor.extract(job(0), new byte[] {1}))
        .isInstanceOf(OcrTimeoutException.class);
  }

  @Test
  void aRepeatedOcrTimeoutBecomesAQualityFailure() {
    when(ocr.recognizeImage(any(), any())).thenThrow(new OcrTimeoutException("lento"));

    assertThatThrownBy(
            () -> extractor.extract(job(ImageTextExtractor.MAX_TIMED_OUT_ATTEMPTS - 1), new byte[] {1}))
        .isInstanceOfSatisfying(
            IngestionQualityBelowThresholdException.class,
            failure -> assertThat(failure.failedRules()).containsExactly(ImageTextExtractor.IMAGE_OCR_TIMEOUT));
  }

  private static RagIngestionJob job(int attempts) {
    return new RagIngestionJob(
        new RagIngestionJob.Identity(UUID.randomUUID(), UUID.randomUUID()),
        new RagIngestionJob.Source(
            "c1",
            SourceType.FILE,
            "https://storage/obj",
            null,
            1,
            new RagIngestionJob.Correlation("tp", "req"),
            "course-materials/x/f.png",
            "hash",
            "image/png",
            "f.png",
            10L,
            null,
            null,
            null, null, null, null, null, null),
        new RagIngestionJob.Progress(RagJobState.RUNNING, attempts, null, null));
  }
}
