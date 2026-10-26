package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.OcrPort;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TessdataAvailabilityTest {

  @Test
  void resolvesTheConfiguredDataPathFirst(@TempDir Path configured, @TempDir Path fallback) {
    assertThat(
            TessdataAvailability.resolve(
                configured.toString(), "/env", List.of(fallback.toString())))
        .isEqualTo(configured.toString());
  }

  @Test
  void fallsBackToTheEnvironmentPrefix(@TempDir Path fallback) {
    assertThat(TessdataAvailability.resolve("", "/env", List.of(fallback.toString())))
        .isEqualTo("/env");
  }

  @Test
  void fallsBackToAnExistingStandardDirectory(@TempDir Path root) throws IOException {
    Path tessdata = root.resolve("tessdata");
    Files.createDirectory(tessdata);

    assertThat(
            TessdataAvailability.resolve(
                null, null, List.of(root.resolve("nope").toString(), tessdata.toString())))
        .isEqualTo(tessdata.toString());
  }

  @Test
  void standardDataPathsPreferTheNewestVersion(@TempDir Path root) throws IOException {
    Files.createDirectories(root.resolve("4.00/tessdata"));
    Files.createDirectories(root.resolve("5/tessdata"));

    List<String> candidates = TessdataAvailability.standardDataPaths(root);

    assertThat(candidates).first().isEqualTo(root.resolve("5/tessdata").toString());
  }

  @Test
  void aMissingFallbackResolvesToNull() {
    assertThat(TessdataAvailability.resolve("", "", List.of("/no/existe"))).isNull();
  }

  @Test
  void reportsAMissingLanguageForANullOrBlankLanguage(@TempDir Path tessdata) {
    assertThat(TessdataAvailability.reason(tessdata.toString(), null))
        .isEqualTo(OcrPort.UNAVAILABLE_LANGUAGE_MISSING);
    assertThat(TessdataAvailability.reason(tessdata.toString(), " "))
        .isEqualTo(OcrPort.UNAVAILABLE_LANGUAGE_MISSING);
  }

  @Test
  void reportsAMissingDataPathWhenTheDirectoryDoesNotExist() {
    assertThat(TessdataAvailability.reason("/no/existe/tessdata", "spa"))
        .isEqualTo(OcrPort.UNAVAILABLE_DATA_PATH_MISSING);
    assertThat(TessdataAvailability.available("/no/existe/tessdata", "spa")).isFalse();
  }

  @Test
  void reportsAMissingLanguageWhenTheTraineddataIsAbsent(@TempDir Path tessdata)
      throws IOException {
    Files.createFile(tessdata.resolve("spa.traineddata"));

    assertThat(TessdataAvailability.reason(tessdata.toString(), "spa+eng"))
        .isEqualTo(OcrPort.UNAVAILABLE_LANGUAGE_MISSING);
  }

  @Test
  void isAvailableWhenEveryLanguageIsPresent(@TempDir Path tessdata) throws IOException {
    Files.createFile(tessdata.resolve("spa.traineddata"));
    Files.createFile(tessdata.resolve("eng.traineddata"));

    assertThat(TessdataAvailability.reason(tessdata.toString(), "spa+eng")).isNull();
    assertThat(TessdataAvailability.available(tessdata.toString(), "spa+eng")).isTrue();
  }
}
