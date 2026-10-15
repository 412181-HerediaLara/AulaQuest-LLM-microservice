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

/** Verifies the additive hierarchical calibration paths in the published contract. */
class OpenApiHierarchicalCalibrationContractTest {
  private static final Path CONTRACT = Path.of("..", "docs", "contracts", "llm-service.openapi.yaml");

  @Test
  void hierarchicalPathsArePresentWithoutReplacingLegacyOperations() throws IOException {
    Map<?, ?> document;
    try (InputStream stream = Files.newInputStream(CONTRACT)) {
      document = (Map<?, ?>) new Yaml().load(stream);
    }
    Set<String> paths = ((Map<?, ?>) document.get("paths")).keySet().stream()
        .map(String.class::cast).collect(Collectors.toSet());
    assertThat(paths).contains(
        "/courses/{courseCohorteId}/challenge-calibrations",
        "/courses/{courseCohorteId}/challenge-calibrations/{challengeId}/draft",
        "/courses/{courseCohorteId}/challenge-calibrations/{challengeId}/rebase",
        "/courses/{courseCohorteId}/challenge-calibrations/{challengeId}/reviews",
        "/courses/{courseCohorteId}/calibrations/{runId}/metrics");
    assertThat(paths).contains("/courses/{courseId}/calibrations");
  }
}
