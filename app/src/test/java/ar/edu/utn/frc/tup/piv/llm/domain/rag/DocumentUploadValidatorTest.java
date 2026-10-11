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
  void rejectsAFileShorterThanAnySignature() {
    byte[] truncated = {'%', 'P'};
    assertThatThrownBy(() -> validator.validateContent(truncated, "corto.pdf"))
        .isInstanceOf(InvalidDocumentSourceException.class)
        .hasMessageContaining("no es un documento válido");
  }

  @Test
  void acceptsAFileExactlyAtTheLimit() {
    byte[] atLimit = new byte[(int) MAX];
    atLimit[0] = '%';
    atLimit[1] = 'P';
    atLimit[2] = 'D';
    atLimit[3] = 'F';
    atLimit[4] = '-';
    assertThatCode(() -> validator.validateContent(atLimit, "limite.pdf"))
        .doesNotThrowAnyException();
  }

  @Test
  void rejectsEmptyAndOversized() {
    assertThatThrownBy(() -> validator.validateContent(new byte[0], "a.pdf"))
        .isInstanceOf(InvalidDocumentSourceException.class)
        .hasMessageContaining("está vacío");
    assertThatThrownBy(() -> validator.validateContent(oversizedPdf(), "grande.pdf"))
        .isInstanceOf(InvalidDocumentSourceException.class)
        .hasMessageContaining("supera el máximo")
        .hasMessageContaining("1 MB");
  }

  @Test
  void eachRejectionHasItsOwnMessage() {
    // El motivo concreto importa: el docente necesita saber si corregir el
    // tamaño, el formato o la firma, no un "archivo inválido" genérico.
    assertThatThrownBy(() -> validator.validateContent(new byte[0], "a.pdf"))
        .hasMessageContaining("está vacío");
    assertThatThrownBy(() -> validator.validateContent(oversizedPdf(), "a.pdf"))
        .hasMessageContaining("supera el máximo");
    assertThatThrownBy(() -> validator.validateContent(new byte[] {0x00, 0x01}, "a.pdf"))
        .hasMessageContaining("no es un documento válido");
  }

  private static byte[] oversizedPdf() {
    byte[] big = new byte[(int) MAX + 1];
    big[0] = '%';
    big[1] = 'P';
    big[2] = 'D';
    big[3] = 'F';
    big[4] = '-';
    return big;
  }

  @Test
  void validatePdfMediaTypeAcceptsOnlyPdf() {
    assertThatCode(() -> validator.validatePdfMediaType("application/pdf"))
        .doesNotThrowAnyException();
    assertThatThrownBy(() -> validator.validatePdfMediaType("application/msword"))
        .isInstanceOf(MaterialRejectionException.class)
        .hasFieldOrPropertyWithValue("code", DocumentUploadValidator.UNSUPPORTED_MEDIA_TYPE);
  }

  @Test
  void validateDeclaredMaterialSizeEnforcesTheContractCap() {
    assertThatCode(() -> validator.validateDeclaredMaterialSize(1024L))
        .doesNotThrowAnyException();
    assertThatCode(
            () -> validator.validateDeclaredMaterialSize(DocumentUploadValidator.MAX_DECLARED_BYTES))
        .doesNotThrowAnyException();
    assertThatThrownBy(() -> validator.validateDeclaredMaterialSize(null))
        .isInstanceOf(MaterialRejectionException.class)
        .hasFieldOrPropertyWithValue("code", DocumentUploadValidator.SIZE_LIMIT_EXCEEDED);
    assertThatThrownBy(() -> validator.validateDeclaredMaterialSize(0L))
        .isInstanceOf(MaterialRejectionException.class)
        .hasFieldOrPropertyWithValue("code", DocumentUploadValidator.SIZE_LIMIT_EXCEEDED);
    assertThatThrownBy(
            () ->
                validator.validateDeclaredMaterialSize(
                    DocumentUploadValidator.MAX_DECLARED_BYTES + 1))
        .isInstanceOf(MaterialRejectionException.class)
        .hasFieldOrPropertyWithValue("code", DocumentUploadValidator.SIZE_LIMIT_EXCEEDED);
  }

  @Test
  void validatePdfSignatureRejectsAnythingWithoutThePdfMagic() {
    assertThatCode(() -> validator.validatePdfSignature("%PDF-1.7".getBytes()))
        .doesNotThrowAnyException();
    assertThatThrownBy(() -> validator.validatePdfSignature("PK\u0003\u0004docx".getBytes()))
        .isInstanceOf(MaterialRejectionException.class)
        .hasFieldOrPropertyWithValue("code", DocumentUploadValidator.INVALID_FILE);
    assertThatThrownBy(() -> validator.validatePdfSignature(null))
        .isInstanceOf(MaterialRejectionException.class)
        .hasFieldOrPropertyWithValue("code", DocumentUploadValidator.INVALID_FILE);
  }
}
