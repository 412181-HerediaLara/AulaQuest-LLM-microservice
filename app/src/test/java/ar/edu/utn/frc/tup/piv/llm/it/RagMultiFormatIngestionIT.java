package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagIngestionService;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import java.io.ByteArrayOutputStream;
import java.util.UUID;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Ingesta multiformato (contrato de material v1.3.0): un DOCX (Office OOXML) y un CSV se indexan
 * igual que un PDF. El embedding es texto puro: el formato solo cambia la extracción.
 */
class RagMultiFormatIngestionIT extends AbstractIntegrationIT {

  @Autowired RagIngestionService ingestion;

  private final CallerIdentity actor =
      new CallerIdentity("practice-service", UUID.randomUUID(), null, null);

  @Test
  void aDocxMaterialIsIndexedLikeAPdf() throws Exception {
    UUID cohort = UUID.randomUUID();

    RagDocument document =
        ingestion.upload(cohort, "resumen.docx", docx(), UUID.randomUUID(), actor);

    assertThat(document.active()).isTrue();
    assertThat(document.chunkCount()).isGreaterThanOrEqualTo(1);
    assertThat(chunksOf(document)).isGreaterThanOrEqualTo(1);
  }

  @Test
  void anXlsxMaterialIsIndexedLikeAPdf() throws Exception {
    UUID cohort = UUID.randomUUID();

    RagDocument document =
        ingestion.upload(cohort, "notas.xlsx", xlsx(), UUID.randomUUID(), actor);

    assertThat(document.active()).isTrue();
    assertThat(chunksOf(document)).isGreaterThanOrEqualTo(1);
  }

  private int chunksOf(RagDocument document) {
    return jdbc.queryForObject(
        "select count(*) from llm.rag_chunks where document_id = ?",
        Integer.class,
        document.id());
  }

  private byte[] xlsx() throws Exception {
    try (XSSFWorkbook workbook = new XSSFWorkbook();
        ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      var sheet = workbook.createSheet("Notas");
      var header = sheet.createRow(0);
      header.createCell(0).setCellValue("nombre");
      header.createCell(1).setCellValue("nota");
      var row = sheet.createRow(1);
      row.createCell(0)
          .setCellValue(
              "Contenido del material de Excel con texto suficientemente largo como para superar"
                  + " el mínimo de fragmentación del indexador RAG y quedar indexado.");
      row.createCell(1).setCellValue(9);
      workbook.write(out);
      return out.toByteArray();
    }
  }

  private byte[] docx() throws Exception {
    try (XWPFDocument document = new XWPFDocument();
        ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      XWPFParagraph paragraph = document.createParagraph();
      XWPFRun run = paragraph.createRun();
      run.setText(
          "Contenido del material de Office con texto suficiente para superar el mínimo de"
              + " fragmentación y quedar indexado.");
      document.write(out);
      return out.toByteArray();
    }
  }
}
