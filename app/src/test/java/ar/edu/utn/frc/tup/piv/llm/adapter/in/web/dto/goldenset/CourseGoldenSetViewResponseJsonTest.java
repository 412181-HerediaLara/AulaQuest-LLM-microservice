package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.CourseGoldenSetView;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Fija el JSON del listado de Golden Sets: la pantalla de lanzar calibración elige con él los
 * casos preparados para la rúbrica. */
class CourseGoldenSetViewResponseJsonTest {
  private final ObjectMapper mapper = new ObjectMapper()
      .setSerializationInclusion(JsonInclude.Include.NON_NULL);

  @Test
  void aListedVersionDerivedForAPackExposesThePackAndItsKeys() {
    UUID pack = UUID.randomUUID();
    var view = new CourseGoldenSetView(UUID.randomUUID(), UUID.randomUUID(), "Casos", 1,
        "PUBLISHED", null, List.of(), null, null, pack, List.of("autonomia", "claridad"));

    JsonNode json = mapper.valueToTree(CourseGoldenSetViewResponse.from(view));

    assertThat(json.get("prepared_for_rubric_version_id").asText()).isEqualTo(pack.toString());
    assertThat(json.get("prepared_dimension_keys"))
        .extracting(JsonNode::asText)
        .containsExactly("autonomia", "claridad");
  }

  @Test
  void aListedVersionNotDerivedForAPackHasNoPack() {
    var view = new CourseGoldenSetView(UUID.randomUUID(), UUID.randomUUID(), "Casos", 1,
        "PUBLISHED", null, List.of());

    JsonNode json = mapper.valueToTree(CourseGoldenSetViewResponse.from(view));

    assertThat(json.has("prepared_for_rubric_version_id")).isFalse();
    assertThat(json.has("prepared_dimension_keys")).isFalse();
  }
}
