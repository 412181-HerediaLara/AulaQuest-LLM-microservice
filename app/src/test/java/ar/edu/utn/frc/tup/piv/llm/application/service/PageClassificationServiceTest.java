package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractionRoute;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.PageClassifier;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.PageSignals;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.PageType;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagPage;
import java.util.List;
import org.junit.jupiter.api.Test;

class PageClassificationServiceTest {

  private final PageClassificationService service =
      new PageClassificationService(new PageClassifier(0.15, 0.30));

  @Test
  void classifiesEachPageFromItsTextAndSignals() {
    List<ExtractedPage> pages =
        List.of(
            new ExtractedPage(1, "x".repeat(3000)),
            new ExtractedPage(2, "", new PageSignals(0.9, false, false)),
            new ExtractedPage(3, "texto", new PageSignals(0.0, true, false)),
            new ExtractedPage(4, "texto", new PageSignals(0.0, false, true)));

    List<RagPage> classified = service.classify(pages);

    assertThat(classified)
        .extracting(RagPage::pageType)
        .containsExactly(PageType.TEXT, PageType.SCANNED_TEXT, PageType.TABLE, PageType.DIAGRAM);
    assertThat(classified)
        .extracting(RagPage::extractionRoute)
        .containsExactly(
            ExtractionRoute.TEXT,
            ExtractionRoute.OCR,
            ExtractionRoute.TABLE_EXTRACTION,
            ExtractionRoute.VISION);
    assertThat(classified.get(0).characterCount()).isEqualTo(3000);
  }

  @Test
  void aNullListYieldsNoPages() {
    assertThat(service.classify(null)).isEmpty();
  }

  @Test
  void aPageWithNullTextIsTreatedAsEmpty() {
    List<RagPage> classified = service.classify(List.of(new ExtractedPage(1, null)));

    assertThat(classified).hasSize(1);
    assertThat(classified.get(0).characterCount()).isZero();
    assertThat(classified.get(0).pageType()).isEqualTo(PageType.TEXT);
  }
}
