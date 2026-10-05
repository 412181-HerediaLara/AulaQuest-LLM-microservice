package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class PageEvidenceTest {

  @Test
  void fromTextDerivesDensityFromTheTextLength() {
    String halfPage = "a".repeat(PageEvidence.FULL_PAGE_TEXT_CHARS / 2);

    PageEvidence evidence = PageEvidence.fromText(3, halfPage, 0.2);

    assertThat(evidence.pageIndex()).isEqualTo(3);
    assertThat(evidence.textDensity()).isEqualTo(0.5);
    assertThat(evidence.imageAreaRatio()).isEqualTo(0.2);
  }

  @Test
  void fromTextCapsDensityAtOneAndToleratesMissingText() {
    String overflow = "a".repeat(PageEvidence.FULL_PAGE_TEXT_CHARS * 2);

    assertThat(PageEvidence.fromText(1, overflow, 0.0).textDensity()).isEqualTo(1.0);
    assertThat(PageEvidence.fromText(1, null, 0.0).textDensity()).isEqualTo(0.0);
  }

  @Test
  void rejectsAPageIndexBelowOne() {
    assertThatThrownBy(() -> new PageEvidence(0, 0.5, 0.5))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("pageIndex");
  }

  @Test
  void rejectsADensityOutsideTheUnitRange() {
    assertThatThrownBy(() -> new PageEvidence(1, -0.01, 0.5))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("textDensity");
    assertThatThrownBy(() -> new PageEvidence(1, 1.5, 0.5))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("textDensity");
  }

  @Test
  void rejectsAnImageRatioOutsideTheUnitRange() {
    assertThatThrownBy(() -> new PageEvidence(1, 0.5, -0.1))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("imageAreaRatio");
    assertThatThrownBy(() -> new PageEvidence(1, 0.5, 1.1))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("imageAreaRatio");
  }

  @Test
  void rejectsNonNumericDensitiesAndImageRatios() {
    assertThatThrownBy(() -> new PageEvidence(1, Double.NaN, 0.5))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("textDensity");
    assertThatThrownBy(() -> new PageEvidence(1, 0.5, Double.NaN))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("imageAreaRatio");
    assertThatThrownBy(() -> new PageEvidence(1, 0.5, Double.POSITIVE_INFINITY))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("imageAreaRatio");
  }

  @Test
  void fromTextCarriesTheTableAndDiagramSignals() {
    PageEvidence evidence = PageEvidence.fromText(4, "texto", 0.2, true, false);

    assertThat(evidence.hasTables()).isTrue();
    assertThat(evidence.hasDiagram()).isFalse();
    assertThat(evidence.pageIndex()).isEqualTo(4);
  }
}
