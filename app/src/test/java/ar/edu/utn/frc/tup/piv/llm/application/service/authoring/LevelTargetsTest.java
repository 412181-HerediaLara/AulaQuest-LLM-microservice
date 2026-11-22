package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringFixtures.dimension;
import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAnchor;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAnchors;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricDimensionSpec;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** El nivel pedido a la generación sale de las anclas de la dimensión del docente, por ancla más cercana. */
class LevelTargetsTest {
  private static final List<String> KEYS = List.of("autonomia", "claridad");

  private static RubricDimensionSpec withScores(String key, int low, int medium, int high) {
    RubricDimensionSpec base = dimension(key, 50);
    return new RubricDimensionSpec(key, base.name(), base.weight(), base.description(),
        new RubricAnchors(new RubricAnchor("baja", low, null), new RubricAnchor("media", medium, null),
            new RubricAnchor("alta", high, null)));
  }

  @Test
  void withAnchors20_60_90AFortyIsLowAndASeventyTwoIsMedium() {
    var dimensions = List.of(withScores("autonomia", 20, 60, 90), withScores("claridad", 20, 60, 90));

    var anchors = LevelTargets.anchorsOf(Map.of("autonomia", 40, "claridad", 72), KEYS, dimensions);

    assertThat(anchors).containsExactly(Map.entry("autonomia", 20), Map.entry("claridad", 60));
  }

  @Test
  void eachDimensionUsesItsOwnAnchorsAndAKeyOutsideTheRubricUsesTheDefaultOnes() {
    var dimensions = List.of(withScores("autonomia", 10, 50, 95));

    var anchors = LevelTargets.anchorsOf(Map.of("autonomia", 70, "otra", 70), List.of("autonomia"), dimensions);

    assertThat(anchors).containsEntry("autonomia", 50).containsEntry("otra", 60);
  }

  @Test
  void theRequestedLevelAndBehaviourFollowTheTeachersAnchors() {
    var dimensions = List.of(withScores("autonomia", 20, 60, 90), withScores("claridad", 20, 60, 90));
    var json = new AuthoringJson(new ObjectMapper());

    String text = LevelTargets.text(json, "datos\n", Map.of("autonomia", 40, "claridad", 76), dimensions);

    assertThat(text).contains("\"autonomia\":\"LOW\"").contains("\"claridad\":\"HIGH\"");
  }
}
