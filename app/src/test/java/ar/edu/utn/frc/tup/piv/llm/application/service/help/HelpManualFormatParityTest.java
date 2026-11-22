package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPdfValidationException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPublishReport;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * El mismo manual, en PDF y en Markdown, tiene el mismo resultado: mismas
 * funcionalidades publicadas, mismas entradas del reporte y los mismos
 * rechazos con el mismo mensaje (SDD 20).
 */
class HelpManualFormatParityTest {

  private static final String COVER = "MANUAL DE USO DE PLATAFORMA PARA DOCENTES";

  private static final String PDF_BODY = String.join("\n",
      "4. Calificaciones",
      "4.1 Consultar notas",
      "1. Lógica del Sistema y Reglas de Negocio",
      "Propósito y Concepto: Ver las notas.",
      "3. Procedimiento Paso a Paso",
      "Entrá a «Notas».",
      "4.2 Exportar notas",
      "Ruta: http://evil.example",
      "1. Lógica del Sistema y Reglas de Negocio",
      "Propósito y Concepto: Exportar.",
      "4.2 Exportar otra vez",
      "1. Lógica del Sistema y Reglas de Negocio",
      "Propósito y Concepto: Repetida.",
      "4.3 Consultar notas",
      "1. Lógica del Sistema y Reglas de Negocio",
      "Propósito y Concepto: Mismo título.",
      "4.4 Solo título");

  private static final String MARKDOWN_BODY = String.join("\n\n",
      "# 4. Calificaciones",
      "## 4.1 Consultar notas",
      "### 1. Lógica del Sistema y Reglas de Negocio",
      "- **Propósito y Concepto:** Ver las notas.",
      "### 3. Procedimiento Paso a Paso",
      "1. Entrá a «Notas».",
      "## 4.2 Exportar notas",
      "Ruta: http://evil.example",
      "### 1. Lógica del Sistema y Reglas de Negocio",
      "- **Propósito y Concepto:** Exportar.",
      "## 4.2 Exportar otra vez",
      "### 1. Lógica del Sistema y Reglas de Negocio",
      "- **Propósito y Concepto:** Repetida.",
      "## 4.3 Consultar notas",
      "### 1. Lógica del Sistema y Reglas de Negocio",
      "- **Propósito y Concepto:** Mismo título.",
      "## 4.4 Solo título") + "\n";

  private final HelpManualReader pdfReader =
      new HelpManualReader(new HelpPdfExtractor(), new HelpManualParser(), new HelpManualLimits(26_214_400L));

  private final HelpMarkdownManualReader markdownReader = new HelpMarkdownManualReader();

  @Test
  void theSameManualPublishesTheSameFeaturesAndReportsTheSameEntries() throws IOException {
    HelpParsedManual pdf = pdfReader.read(pdf(COVER + "\n" + PDF_BODY), HelpAudience.PROFESSOR).parsed();
    HelpParsedManual markdown = markdown(COVER + "\n\n" + MARKDOWN_BODY, HelpAudience.PROFESSOR);

    assertThat(keys(pdf.features())).containsExactly("4.1 Consultar notas", "4.2 Exportar notas")
        .isEqualTo(keys(markdown.features()));
    assertThat(summary(pdf.report())).containsExactly(
        "WARNING ROUTE_INVALID 4.2", "SKIPPED FEATURE_NUMBER_DUPLICATED 4.2",
        "SKIPPED FEATURE_TITLE_DUPLICATED 4.3", "SKIPPED FEATURE_WITHOUT_BLOCKS 4.4")
        .isEqualTo(summary(markdown.report()));
    assertThat(pdf.features()).allSatisfy(feature -> assertThat(feature.route()).isNull());
    assertThat(markdown.features()).allSatisfy(feature -> assertThat(feature.route()).isNull());
    assertThat(pdf.report().publishedFeatures()).isEqualTo(markdown.report().publishedFeatures());
    assertThat(pdf.report().skippedFeatures()).isEqualTo(markdown.report().skippedFeatures());
    assertThat(pdf.report().warningCount()).isEqualTo(markdown.report().warningCount());
  }

  @Test
  void aCoverForAnotherAudienceIsRejectedWithTheSameMessage() throws IOException {
    Throwable pdf = catchThrowable(() -> pdfReader.read(pdf(COVER + "\n" + PDF_BODY), HelpAudience.GESTOR));
    Throwable markdown = catchThrowable(() -> markdown(COVER + "\n\n" + MARKDOWN_BODY, HelpAudience.GESTOR));

    assertThat(pdf).isInstanceOf(HelpPdfValidationException.class)
        .hasMessage("La portada declara la audiencia PROFESSOR y elegiste GESTOR");
    assertThat(markdown).isInstanceOf(HelpPdfValidationException.class).hasMessage(pdf.getMessage());
  }

  @Test
  void aCoverWithoutTitleIsRejectedWithTheSameMessage() throws IOException {
    Throwable pdf = catchThrowable(() -> pdfReader.read(pdf("Guía rápida\n" + PDF_BODY), HelpAudience.PROFESSOR));
    Throwable markdown = catchThrowable(() -> markdown("Guía rápida\n\n" + MARKDOWN_BODY, HelpAudience.PROFESSOR));

    assertThat(pdf).isInstanceOf(HelpPdfValidationException.class).hasMessage(HelpManualRules.COVER_MESSAGE);
    assertThat(markdown).isInstanceOf(HelpPdfValidationException.class).hasMessage(pdf.getMessage());
  }

  @Test
  void aManualWithoutPublishableFeaturesIsRejectedWithTheSameMessage() throws IOException {
    Throwable pdf = catchThrowable(() -> pdfReader.read(pdf(COVER + "\n4.4 Solo título"), HelpAudience.PROFESSOR));
    Throwable markdown = catchThrowable(() -> markdown(COVER + "\n\n## 4.4 Solo título\n", HelpAudience.PROFESSOR));

    assertThat(pdf).isInstanceOf(HelpPdfValidationException.class)
        .hasMessageStartingWith("El manual no tiene ninguna funcionalidad válida (1 omitidas)");
    assertThat(markdown).isInstanceOf(HelpPdfValidationException.class).hasMessage(pdf.getMessage());
  }

  @Test
  void thePdfReportsItsPagesAndHasNoImages() throws IOException {
    HelpManualReader.Read read = pdfReader.read(pdf(COVER + "\n" + PDF_BODY), HelpAudience.PROFESSOR);

    assertThat(read.pageCount()).isEqualTo(1);
    assertThat(read.parsed().report().imageCount()).isZero();
    assertThat(read.parsed().stepDetails()).isEmpty();
    assertThat(read.parsed().report().entries()).allSatisfy(entry -> {
      assertThat(entry.line()).isNull();
      assertThat(entry.message()).contains("(página 1)");
    });
  }

  private static byte[] pdf(String text) throws IOException {
    return HelpManualPdfFixture.pdf(text, false);
  }

  private HelpParsedManual markdown(String markdown, HelpAudience audience) {
    return markdownReader.read(new HelpManualPackage(markdown, Map.of()), audience).parsed();
  }

  private static List<String> keys(List<HelpParsedFeature> features) {
    return features.stream().map(feature -> feature.featureNumber() + " " + feature.featureTitle()).toList();
  }

  private static List<String> summary(HelpPublishReport report) {
    return report.entries().stream()
        .map(entry -> entry.severity() + " " + entry.code() + " " + entry.featureNumber()).toList();
  }
}
