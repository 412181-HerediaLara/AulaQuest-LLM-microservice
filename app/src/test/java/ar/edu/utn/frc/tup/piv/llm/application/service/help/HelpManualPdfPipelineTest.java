package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;

/** Un PDF real (PDFBox) pasa por el extractor y el parser, con una funcionalidad partida entre páginas. */
class HelpManualPdfPipelineTest {

  private static final String[] PAGE_ONE = {
      "12. Monitoreo, reportes y configuración",
      "12.2 Configurar umbrales de alerta",
      "1. Lógica del Sistema y Reglas de Negocio",
      "Propósito y Concepto: Un umbral fija el rango aceptable de un indicador.",
      "2. Ubicación en la Interfaz",
      "Ruta de Navegación Exacta: Menú lateral › «Monitoreo» › pestaña «Alertas y umbrales».",
      "3. Procedimiento Paso a Paso",
      "Tocá «Nuevo umbral».",
  };

  private static final String[] PAGE_TWO = {
      "En «Indicador a monitorear» (obligatorio), elegí el indicador.",
      "Tocá «Crear umbral».",
      "5. Errores Comunes, Límites y Reversibilidad",
      "«Ya existe un umbral para el indicador…»: editá el umbral existente.",
  };

  @Test
  void realPdfIsReadIntoTheFeatureBlocks() throws IOException {
    byte[] pdf = pdf(PAGE_ONE, PAGE_TWO);

    List<HelpExtractedPage> pages = new HelpPdfExtractor().extractPages(pdf);
    List<HelpParsedFeature> features = new HelpManualParser().parse(pages).features();

    assertThat(features).hasSize(1);
    HelpParsedFeature feature = features.get(0);
    assertThat(feature.featureNumber()).isEqualTo("12.2");
    assertThat(feature.groupTitle()).isEqualTo("Monitoreo, reportes y configuración");
    assertThat(feature.blocks().get(HelpBlockType.UBICACION)).contains("Menú lateral › «Monitoreo»");
    assertThat(feature.blocks().get(HelpBlockType.PROCEDIMIENTO)).isEqualTo(
        "1. Tocá «Nuevo umbral».\n2. En «Indicador a monitorear» (obligatorio), elegí el indicador.\n"
            + "3. Tocá «Crear umbral».");
    assertThat(feature.blocks().get(HelpBlockType.ERRORES)).startsWith("«Ya existe un umbral");
  }

  private byte[] pdf(String[]... pages) throws IOException {
    try (PDDocument document = new PDDocument()) {
      var font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
      for (String[] lines : pages) {
        PDPage page = new PDPage();
        document.addPage(page);
        try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
          stream.beginText();
          stream.setFont(font, 11);
          stream.setLeading(16);
          stream.newLineAtOffset(40, 740);
          for (String line : lines) {
            stream.showText(line);
            stream.newLine();
          }
          stream.endText();
        }
      }
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      document.save(out);
      return out.toByteArray();
    }
  }
}
