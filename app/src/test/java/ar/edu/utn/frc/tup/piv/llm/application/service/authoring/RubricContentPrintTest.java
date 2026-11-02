package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.service.CourseRubricPackService.PackVersion;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.Anchor;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.Anchors;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.DimensionCustomInput;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAnchor;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAnchors;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricBundle;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricDimensionSpec;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RubricContentPrintTest {
  private static RubricBundle bundle() {
    var anchors = new RubricAnchors(new RubricAnchor("no", 10, "e1"), new RubricAnchor("algo", 50, "e2"),
        new RubricAnchor("sí", 90, "e3"));
    var bundle = mock(RubricBundle.class);
    when(bundle.dimensions()).thenReturn(List.of(
        new RubricDimensionSpec("claridad", "Claridad", new BigDecimal("50.0"), "Se explica", anchors)));
    return bundle;
  }

  private static PackVersion pack(String state, List<DimensionCustomInput> dimensions) {
    return new PackVersion(UUID.randomUUID(), UUID.randomUUID(), 1, "R", state, 1L, dimensions);
  }

  private static DimensionCustomInput same(String label, Anchors anchors, BigDecimal weight) {
    return new DimensionCustomInput("otra_clave", label, "Se  explica", anchors, weight);
  }

  private static Anchors fullAnchors() {
    return new Anchors(new Anchor("No", 10, "E1"), new Anchor("Algo", 50, "E2"), new Anchor("Sí", 90, "E3"));
  }

  @Test
  void matchesIgnoringKeysCaseSpacesAndTrailingZeros() {
    var published = pack("PUBLISHED", List.of(same(" claridad ", fullAnchors(), new BigDecimal("50"))));

    assertThat(RubricContentPrint.sameAs(List.of(published), bundle())).contains(published);
  }

  @Test
  void ignoresDraftsAndPacksWithoutDimensions() {
    var draft = pack("DRAFT", List.of(same("Claridad", fullAnchors(), new BigDecimal("50"))));
    var empty = pack("PUBLISHED", null);

    assertThat(RubricContentPrint.sameAs(List.of(draft, empty), bundle())).isEmpty();
  }

  @Test
  void toleratesMissingAnchorsLabelAndWeightWithoutMatching() {
    var noAnchors = pack("PUBLISHED", List.of(same("Claridad", null, null)));
    var partial = pack("PUBLISHED", List.of(same(null, new Anchors(null, null, null), new BigDecimal("50"))));

    assertThat(RubricContentPrint.sameAs(List.of(noAnchors, partial), bundle())).isEmpty();
  }

  @Test
  void differentWeightDoesNotMatch() {
    var other = pack("PUBLISHED", List.of(same("Claridad", fullAnchors(), new BigDecimal("40"))));

    assertThat(RubricContentPrint.sameAs(List.of(other), bundle())).isEmpty();
  }
}
