package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class RagPageTest {

  @Test
  void ofDerivesTheRouteFromTheClassification() {
    RagPage page = RagPage.of(PageClassification.of(3, PageType.TABLE), 1200, 0.4);

    assertThat(page.pageNumber()).isEqualTo(3);
    assertThat(page.pageType()).isEqualTo(PageType.TABLE);
    assertThat(page.extractionRoute()).isEqualTo(ExtractionRoute.TABLE_EXTRACTION);
    assertThat(page.characterCount()).isEqualTo(1200);
    assertThat(page.imageAreaRatio()).isEqualTo(0.4);
  }

  @Test
  void rejectsIncompleteOrOutOfRangeValues() {
    assertThatThrownBy(() -> new RagPage(0, PageType.TEXT, ExtractionRoute.TEXT, 0, 0.0))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("pageNumber");
    assertThatThrownBy(() -> new RagPage(1, null, ExtractionRoute.TEXT, 0, 0.0))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("obligatorios");
    assertThatThrownBy(() -> new RagPage(1, PageType.TEXT, ExtractionRoute.TEXT, -1, 0.0))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("characterCount");
    assertThatThrownBy(() -> new RagPage(1, PageType.TEXT, ExtractionRoute.TEXT, 0, 1.5))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("imageAreaRatio");
  }
}
