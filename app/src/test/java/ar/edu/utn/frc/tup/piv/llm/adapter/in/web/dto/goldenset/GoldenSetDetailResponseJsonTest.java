package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetDetail;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Fija el JSON del detalle de un Golden Set: el editor de casos lee de él las claves del pack. */
class GoldenSetDetailResponseJsonTest {
  private final ObjectMapper mapper = new ObjectMapper();

  @Test
  void aGoldenSetDerivedForAPackExposesThePackAndItsKeys() {
    UUID version = UUID.randomUUID();
    UUID pack = UUID.randomUUID();
    var detail = new GoldenSetDetail(version, UUID.randomUUID(), "Base", 2, "DRAFT",
        UUID.randomUUID(), List.of(), pack, List.of("AUTONOMY", "TESTS"), null);

    JsonNode json = mapper.valueToTree(GoldenSetDetailResponse.from(detail));

    assertThat(json.get("id").asText()).isEqualTo(version.toString());
    assertThat(json.get("prepared_for_rubric_version_id").asText()).isEqualTo(pack.toString());
    assertThat(json.get("prepared_dimension_keys"))
        .extracting(JsonNode::asText)
        .containsExactly("AUTONOMY", "TESTS");
  }

  @Test
  void aGoldenSetNotDerivedForAPackHasNoPackAndNoKeys() {
    var detail = new GoldenSetDetail(UUID.randomUUID(), UUID.randomUUID(), "Base", 1,
        "PUBLISHED", null, List.of());

    JsonNode json = mapper.valueToTree(GoldenSetDetailResponse.from(detail));

    assertThat(json.get("prepared_for_rubric_version_id").isNull()).isTrue();
    assertThat(json.get("prepared_dimension_keys")).isEmpty();
  }
}
