package ar.edu.utn.frc.tup.piv.llm.domain.notebook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class PdfConfigAndBudgetTest {

  private static PdfConfig config(int pages, boolean cover, boolean toc) {
    return new PdfConfig("Microservicios", pages, null, null, cover, toc, true, null);
  }

  @Test
  void defaultsTheSizesAndDropsTheIndexUnderThreePages() {
    var config = new PdfConfig("  Mi   resumen ", 2, null, null, true, true, true, null);

    assertThat(config.name()).isEqualTo("Mi resumen");
    assertThat(config.pageSize()).isEqualTo(PdfConfig.PageSize.A4);
    assertThat(config.fontSize()).isEqualTo(PdfConfig.FontSize.NORMAL);
    assertThat(config.toc()).isFalse();
    assertThat(config.labelIds()).isEmpty();
    assertThat(config(3, true, true).toc()).isTrue();
  }

  @Test
  void rejectsABadNameOrNoPages() {
    assertThatThrownBy(() -> new PdfConfig("ab", 1, null, null, true, true, true, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new PdfConfig(null, 1, null, null, true, true, true, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new PdfConfig("x".repeat(121), 1, null, null, true, true, true, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> config(0, true, true)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void makesASafeFileName() {
    assertThat(config(1, true, true).fileName()).isEqualTo("Microservicios.pdf");
    assertThat(PdfConfig.fileNameOf("a/b:c*?.PDF")).isEqualTo("a-b-c--.pdf");
    assertThat(PdfConfig.fileNameOf("   ")).isEqualTo("resumen.pdf");
    assertThat(PdfConfig.fileNameOf(null)).isEqualTo("resumen.pdf");
  }

  @Test
  void readsTheCatalogs() {
    assertThat(PdfConfig.PageSize.of("letter")).contains(PdfConfig.PageSize.LETTER);
    assertThat(PdfConfig.PageSize.of("x")).isEmpty();
    assertThat(PdfConfig.PageSize.of(null)).isEmpty();
    assertThat(PdfConfig.FontSize.of("LARGE")).contains(PdfConfig.FontSize.LARGE);
    assertThat(PdfConfig.FontSize.LARGE.points()).isEqualTo(13f);
    assertThat(PdfConfig.FontSize.LARGE.wire()).isEqualTo("large");
    assertThat(PdfConfig.PageSize.A4.wire()).isEqualTo("a4");
  }

  @Test
  void costsOneInteractionEveryTwoPages() {
    assertThat(PageBudget.interactions(1)).isEqualTo(1);
    assertThat(PageBudget.interactions(2)).isEqualTo(1);
    assertThat(PageBudget.interactions(3)).isEqualTo(2);
    assertThat(PageBudget.interactions(10)).isEqualTo(5);
  }

  @Test
  void splitsTheWordsByDepthAndPartsLongSections() {
    var plan = new SummaryPlan("Título", "", null, List.of(
        new SummaryPlan.Section(null, "Breve", "", SummaryPlan.Depth.BRIEF, false, false),
        new SummaryPlan.Section(null, "Profunda", "", SummaryPlan.Depth.DEEP, false, false)), List.of(), List.of());

    var short1 = PageBudget.split(plan, config(1, false, false));
    var long10 = PageBudget.split(plan, config(10, true, true));

    assertThat(short1.get(1).words()).isGreaterThan(short1.get(0).words());
    assertThat(short1).allSatisfy(budget -> assertThat(budget.parts()).isEqualTo(1));
    assertThat(long10.get(1).parts()).isGreaterThan(1);
    assertThat(PageBudget.calls(long10)).isEqualTo(long10.get(0).parts() + long10.get(1).parts());
  }

  @Test
  void theContentKnowsItsLongestSectionAndReplacesOne() {
    var content = new PdfContent("T", List.of(new PdfContent.Section("A", "uno dos", false),
        new PdfContent.Section("B", "uno dos tres", false)), null);

    assertThat(content.longestSection()).isEqualTo(1);
    assertThat(content.withSection(0, content.sections().get(0).withMarkdown("x")).sections().get(0).markdown())
        .isEqualTo("x");
    assertThat(new PdfContent("T", List.of(), List.of()).longestSection()).isEqualTo(-1);
    assertThat(new PdfContent.Section("A", null, true).words()).isZero();
  }
}
