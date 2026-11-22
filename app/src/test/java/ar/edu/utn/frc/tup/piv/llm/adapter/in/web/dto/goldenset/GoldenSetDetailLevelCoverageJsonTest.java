package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenSetLevelCoverage;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetDetail;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** El campo opcional level_coverage del detalle del golden set (decisión 13). */
class GoldenSetDetailLevelCoverageJsonTest {
  private final ObjectMapper json = new ObjectMapper();

  private static GoldenSetDetail detail(GoldenSetLevelCoverage.Report coverage) {
    return new GoldenSetDetail(UUID.randomUUID(), UUID.randomUUID(), "Set", 1, "DRAFT", null, List.of(),
        UUID.randomUUID(), List.of("a"), coverage);
  }

  @Test
  void theCoverageGoesOutWithItsStatusAndCriteria() throws Exception {
    var coverage = new GoldenSetLevelCoverage.Report(GoldenSetLevelCoverage.Status.INCOMPLETE,
        List.of(new GoldenSetLevelCoverage.CriterionMissing("a", Map.of("LOW", 0, "MEDIUM", 1, "HIGH", 1))));

    JsonNode body = json.readTree(json.writeValueAsString(GoldenSetDetailResponse.from(detail(coverage))));

    JsonNode level = body.path("level_coverage");
    assertThat(level.path("status").asText()).isEqualTo("INCOMPLETE");
    assertThat(level.path("criteria")).hasSize(1);
    assertThat(level.path("criteria").get(0).path("criterion").asText()).isEqualTo("a");
    assertThat(level.path("criteria").get(0).path("missing").path("MEDIUM").asInt()).isEqualTo(1);
  }

  @Test
  void aDetailWithoutCoverageOmitsTheField() throws Exception {
    String body = json.writeValueAsString(GoldenSetDetailResponse.from(detail(null)));

    assertThat(body).doesNotContain("level_coverage");
  }
}
