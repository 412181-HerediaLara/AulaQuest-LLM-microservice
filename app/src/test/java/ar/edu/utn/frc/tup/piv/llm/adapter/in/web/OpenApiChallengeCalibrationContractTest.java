package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/** Contrato de las rutas de calibración por desafío: las del mecanismo de overlays se retiraron (4.104.0). */
class OpenApiChallengeCalibrationContractTest {
  private static final Path CONTRACT = Path.of("..", "docs", "contracts", "llm-service.openapi.yaml");

  @Test
  void overlayRoutesAreGoneAndThePanelReadIsPublished() throws IOException {
    Map<?, ?> document;
    try (InputStream stream = Files.newInputStream(CONTRACT)) {
      document = (Map<?, ?>) new Yaml().load(stream);
    }
    Set<String> paths = ((Map<?, ?>) document.get("paths")).keySet().stream()
        .map(String.class::cast).collect(Collectors.toSet());
    assertThat(paths).noneMatch(path -> path.contains("/challenge-calibrations"));
    assertThat(paths).contains(
        "/courses/{courseId}/calibration/challenges",
        "/courses/{courseCohorteId}/calibrations/{runId}/metrics",
        "/courses/{courseId}/calibrations");
    Set<String> schemas = ((Map<?, ?>) ((Map<?, ?>) document.get("components")).get("schemas")).keySet().stream()
        .map(String.class::cast).collect(Collectors.toSet());
    assertThat(schemas).contains("CourseChallengeCalibrations", "CourseChallengeCalibration")
        .doesNotContain("ChallengeCalibrationRequest", "ChallengeCalibrationDraftRequest", "RebaseRequest",
            "ChallengeCalibrationGoverning");
  }
}
