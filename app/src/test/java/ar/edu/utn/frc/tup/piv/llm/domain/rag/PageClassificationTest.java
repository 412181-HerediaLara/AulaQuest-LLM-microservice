package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class PageClassificationTest {

  @Test
  void mapsEveryPageTypeToItsExtractionRoute() {
    assertThat(PageClassification.of(1, PageType.TEXT).extractionRoute())
        .isEqualTo(ExtractionRoute.TEXT);
    assertThat(PageClassification.of(1, PageType.SCANNED_TEXT).extractionRoute())
        .isEqualTo(ExtractionRoute.OCR);
    assertThat(PageClassification.of(1, PageType.TABLE).extractionRoute())
        .isEqualTo(ExtractionRoute.TABLE_EXTRACTION);
    assertThat(PageClassification.of(1, PageType.FIGURE).extractionRoute())
        .isEqualTo(ExtractionRoute.VISION);
    assertThat(PageClassification.of(1, PageType.DIAGRAM).extractionRoute())
        .isEqualTo(ExtractionRoute.VISION);
  }

  @Test
  void rejectsAnInconsistentTypeRoutePair() {
    assertThatThrownBy(() -> new PageClassification(1, PageType.SCANNED_TEXT, ExtractionRoute.TEXT))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("no corresponde");
  }

  @Test
  void rejectsMissingTypeOrRoute() {
    assertThatThrownBy(() -> new PageClassification(1, null, ExtractionRoute.TEXT))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("obligatorios");
    assertThatThrownBy(() -> new PageClassification(1, PageType.TEXT, null))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("obligatorios");
  }

  @Test
  void rejectsAPageIndexBelowOne() {
    assertThatThrownBy(() -> PageClassification.of(0, PageType.TEXT))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("pageIndex");
  }

  @Test
  void aNullPageTypeIsRejectedWithoutANullPointerException() {
    assertThatThrownBy(() -> PageClassification.of(1, null))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("obligatorios");
  }
}
