package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class DocumentUploadValidatorTest {
  private static final long MAX = 1024L * 1024L;
  private final DocumentUploadValidator validator = new DocumentUploadValidator(MAX);

  @Test
  void acceptsPdfSignature() {
    assertThatCode(() -> validator.validateContent("%PDF-1.7 contenido".getBytes(), "a.pdf"))
        .doesNotThrowAnyException();
  }

  @Test
  void acceptsZipBasedOfficeDocuments() {
    byte[] docx = {'P', 'K', 0x03, 0x04, 0x14, 0x00};
    assertThatCode(() -> validator.validateContent(docx, "a.docx")).doesNotThrowAnyException();
  }

  @Test
  void acceptsLegacyOle2Documents() {
    byte[] doc = {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A,
        (byte) 0xE1, 0x00};
    assertThatCode(() -> validator.validateContent(doc, "a.doc")).doesNotThrowAnyException();
  }

  @Test
  void acceptsRtf() {
    assertThatCode(() -> validator.validateContent("{\\rtf1 contenido}".getBytes(), "a.rtf"))
        .doesNotThrowAnyException();
  }

  @Test
  void rejectsBinaryWithoutAKnownSignature() {
    byte[] junk = {0x00, 0x01, 0x02, 0x03, 0x04};
    assertThatThrownBy(() -> validator.validateContent(junk, "a.bin"))
        .isInstanceOf(InvalidDocumentSourceException.class)
        .hasMessageContaining("no es un documento válido");
  }

  @Test
  void rejectsEmptyAndOversized() {
    assertThatThrownBy(() -> validator.validateContent(new byte[0], "a.pdf"))
        .isInstanceOf(InvalidDocumentSourceException.class);
    byte[] big = new byte[(int) MAX + 1];
    big[0] = '%';
    big[1] = 'P';
    big[2] = 'D';
    big[3] = 'F';
    big[4] = '-';
    assertThatThrownBy(() -> validator.validateContent(big, "grande.pdf"))
        .isInstanceOf(InvalidDocumentSourceException.class)
        .hasMessageContaining("supera el máximo");
  }
}
