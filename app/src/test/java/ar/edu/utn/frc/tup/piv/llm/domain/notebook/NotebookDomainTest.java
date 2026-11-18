package ar.edu.utn.frc.tup.piv.llm.domain.notebook;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Reglas puras del cuaderno: qué se acepta, qué se le dice al alumno cuando
 * una fuente falla y cuándo reintentar sirve. */
class NotebookDomainTest {

  @Test
  void onlyFormatsWithTextAreAcceptedWhateverTheCaseOfTheExtension() {
    assertThat(NotebookUploads.mediaTypeOf("Apunte.PDF")).contains("application/pdf");
    assertThat(NotebookUploads.mediaTypeOf("notas.md")).contains("text/markdown");
    assertThat(NotebookUploads.mediaTypeOf("foto.png")).isEmpty();
    assertThat(NotebookUploads.mediaTypeOf("sin-extension")).isEmpty();
    assertThat(NotebookUploads.mediaTypeOf(null)).isEmpty();
    assertThat(NotebookUploads.acceptedTypes()).contains("application/pdf").doesNotContain("image/png");
    assertThat(List.copyOf(NotebookUploads.acceptedTypes())).isSorted();
  }

  @Test
  void theNameLosesThePathAndIsBounded() {
    assertThat(NotebookUploads.displayName("C:\\Users\\a\\apunte.pdf")).isEqualTo("apunte.pdf");
    assertThat(NotebookUploads.displayName("/tmp/x/notas.txt")).isEqualTo("notas.txt");
    assertThat(NotebookUploads.displayName("  ")).isEqualTo("Fuente");
    assertThat(NotebookUploads.displayName(null)).isEqualTo("Fuente");
    assertThat(NotebookUploads.displayName("a".repeat(400))).hasSize(NotebookUploads.MAX_NAME_CHARS);
  }

  @Test
  void everyKnownFailureHasAPlainMessageAndAnUnknownOneIsOursAndRetryable() {
    for (String code : new String[] {"DOCUMENT_PASSWORD_PROTECTED", "INVALID_FILE", "UNSUPPORTED_MEDIA_TYPE",
        "SIZE_LIMIT_EXCEEDED", "IMAGE_WITHOUT_TEXT", "QUALITY_CHECK_FAILED", "PPT_SLIDES_LOW_TEXT",
        "TRANSCRIPT_UNAVAILABLE", "VIDEO_DISABLED", "SPA_REQUIRES_JAVASCRIPT", "SOURCE_ACCESS_DENIED"}) {
      assertThat(NotebookFailure.of(code).retryable()).as(code).isFalse();
      assertThat(NotebookFailure.of(code).message()).as(code).isNotBlank().doesNotContain("Exception");
    }
    assertThat(NotebookFailure.of("DOCUMENT_PASSWORD_PROTECTED").message()).contains("contraseña");
    assertThat(NotebookFailure.isRetryable("SOURCE_UNREACHABLE")).isTrue();
    assertThat(NotebookFailure.of("SOURCE_UNREACHABLE").message()).contains("enlace");
    assertThat(NotebookFailure.isRetryable("PLATFORM")).isTrue();
    assertThat(NotebookFailure.of("PLATFORM").message()).contains("de nuestro lado");
    assertThat(NotebookFailure.of(null)).isEqualTo(NotebookFailure.of("algo-que-no-conocemos"));
  }

  @Test
  void onlyAFailedSourceCarriesAFailure() {
    assertThat(source(NotebookSourceState.READY, null).failure()).isNull();
    assertThat(source(NotebookSourceState.QUEUED, null).failure()).isNull();
    assertThat(source(NotebookSourceState.FAILED, "INVALID_FILE").failure().retryable()).isFalse();
  }

  private static NotebookSource source(NotebookSourceState state, String code) {
    return new NotebookSource(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), NotebookSourceKind.FILE,
        "a.pdf", null, state, code, OffsetDateTime.now(), false);
  }
}
