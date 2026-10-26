package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.service.RagMetrics;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.OcrPort;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class OcrStartupValidatorTest {

  private final OcrPort ocr = mock(OcrPort.class);
  private final RagMetrics metrics = mock(RagMetrics.class);

  @Test
  void doesNothingWhenOcrIsDisabled() {
    when(ocr.isEnabled()).thenReturn(false);

    assertThatCode(() -> new OcrStartupValidator(ocr, metrics, true).validate())
        .doesNotThrowAnyException();
  }

  @Test
  void doesNothingWhenOcrIsAvailable() {
    when(ocr.isEnabled()).thenReturn(true);
    when(ocr.unavailableReason()).thenReturn(null);

    assertThatCode(() -> new OcrStartupValidator(ocr, metrics, true).validate())
        .doesNotThrowAnyException();
  }

  @Test
  void failsFastWhenOcrIsEnabledWithoutTessdata() {
    when(ocr.isEnabled()).thenReturn(true);
    when(ocr.unavailableReason()).thenReturn(OcrPort.UNAVAILABLE_DATA_PATH_MISSING);

    assertThatThrownBy(() -> new OcrStartupValidator(ocr, metrics, true).validate())
        .isInstanceOf(IllegalStateException.class);
    verify(metrics).recordOcrUnavailable(OcrPort.UNAVAILABLE_DATA_PATH_MISSING);
  }

  @Test
  void degradesWhenFailFastIsOff() {
    when(ocr.isEnabled()).thenReturn(true);
    when(ocr.unavailableReason()).thenReturn(OcrPort.UNAVAILABLE_LANGUAGE_MISSING);

    assertThatCode(() -> new OcrStartupValidator(ocr, metrics, false).validate())
        .doesNotThrowAnyException();
    verify(metrics).recordOcrUnavailable(OcrPort.UNAVAILABLE_LANGUAGE_MISSING);
  }

  @Test
  void theContextDoesNotStartWhenOcrIsEnabledWithoutTessdata() {
    OcrPort unavailableOcr = mock(OcrPort.class);
    when(unavailableOcr.isEnabled()).thenReturn(true);
    when(unavailableOcr.unavailableReason()).thenReturn(OcrPort.UNAVAILABLE_DATA_PATH_MISSING);

    new ApplicationContextRunner()
        .withBean(
            OcrStartupValidator.class,
            () -> new OcrStartupValidator(unavailableOcr, new RagMetrics(), true))
        .run(context -> assertThat(context).hasFailed());
  }
}
