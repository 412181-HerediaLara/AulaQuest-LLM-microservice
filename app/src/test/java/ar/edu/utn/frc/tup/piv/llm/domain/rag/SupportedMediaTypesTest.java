package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SupportedMediaTypesTest {

  @Test
  void theAllowlistHasEveryContractType() {
    assertThat(SupportedMediaTypes.ALL).hasSize(14);
    assertThat(SupportedMediaTypes.ALL)
        .containsAll(SupportedMediaTypes.OFFICE)
        .containsAll(SupportedMediaTypes.TEXT)
        .containsAll(SupportedMediaTypes.IMAGES)
        .contains(SupportedMediaTypes.PDF, SupportedMediaTypes.HTML);
  }

  @Test
  void comparisonsIgnoreCaseAndSurroundingSpaces() {
    assertThat(SupportedMediaTypes.isSupported(" Application/PDF ")).isTrue();
    assertThat(SupportedMediaTypes.isPdf("APPLICATION/PDF")).isTrue();
    assertThat(SupportedMediaTypes.isText("Text/CSV")).isTrue();
    assertThat(SupportedMediaTypes.isMarkdown("Text/Markdown")).isTrue();
    assertThat(SupportedMediaTypes.isHtml("Text/Html")).isTrue();
    assertThat(SupportedMediaTypes.isImage("IMAGE/WEBP")).isTrue();
    assertThat(SupportedMediaTypes.canonical(" Image/PNG ")).isEqualTo("image/png");
  }

  @ParameterizedTest
  @ValueSource(strings = {"image/gif", "application/zip", "application/octet-stream", ""})
  void typesOutsideTheContractAreNotSupported(String mediaType) {
    assertThat(SupportedMediaTypes.isSupported(mediaType)).isFalse();
    assertThat(SupportedMediaTypes.isImage(mediaType)).isFalse();
    assertThat(SupportedMediaTypes.isText(mediaType)).isFalse();
    assertThat(SupportedMediaTypes.isHtml(mediaType)).isFalse();
  }

  @Test
  void nullIsNeverSupported() {
    assertThat(SupportedMediaTypes.canonical(null)).isNull();
    assertThat(SupportedMediaTypes.isSupported(null)).isFalse();
    assertThat(SupportedMediaTypes.isPdf(null)).isFalse();
    assertThat(SupportedMediaTypes.isText(null)).isFalse();
    assertThat(SupportedMediaTypes.isHtml(null)).isFalse();
    assertThat(SupportedMediaTypes.isImage(null)).isFalse();
  }

  @Test
  void onlyPdfOrUndeclaredMaterialKeepsItsBytesForThePdfSteps() {
    byte[] bytes = {1, 2, 3};

    assertThat(SupportedMediaTypes.pdfOnly("Application/PDF", bytes)).isSameAs(bytes);
    assertThat(SupportedMediaTypes.pdfOnly(null, bytes)).isSameAs(bytes);
    assertThat(SupportedMediaTypes.pdfOnly(SupportedMediaTypes.DOCX, bytes)).isNull();
    assertThat(SupportedMediaTypes.pdfOnly(SupportedMediaTypes.PNG, bytes)).isNull();
  }

  @Test
  void familiesDoNotOverlap() {
    assertThat(SupportedMediaTypes.isText(SupportedMediaTypes.PNG)).isFalse();
    assertThat(SupportedMediaTypes.isImage(SupportedMediaTypes.CSV)).isFalse();
    assertThat(SupportedMediaTypes.isPdf(SupportedMediaTypes.DOCX)).isFalse();
    assertThat(SupportedMediaTypes.isHtml(SupportedMediaTypes.MARKDOWN)).isFalse();
    assertThat(SupportedMediaTypes.isMarkdown(SupportedMediaTypes.HTML)).isFalse();
  }
}
