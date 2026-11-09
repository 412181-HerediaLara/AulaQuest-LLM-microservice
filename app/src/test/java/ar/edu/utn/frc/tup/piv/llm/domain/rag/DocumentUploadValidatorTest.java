package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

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

  @Test
  void aMissingOrBlankFileNameIsDescribedGenerically() {
    assertThatThrownBy(() -> validator.validateDeclaredSize(0, null))
        .isInstanceOf(InvalidDocumentSourceException.class)
        .hasMessageContaining("El archivo está vacío");
    assertThatThrownBy(() -> validator.validateDeclaredSize(0, "   "))
        .isInstanceOf(InvalidDocumentSourceException.class)
        .hasMessageContaining("El archivo está vacío");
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

  @ParameterizedTest
  @MethodSource("contractMediaTypes")
  void validateMediaTypeAcceptsEveryContractType(String mediaType) {
    assertThatCode(() -> validator.validateMediaType(mediaType)).doesNotThrowAnyException();
    assertThatCode(() -> validator.validateMediaType(mediaType.toUpperCase(java.util.Locale.ROOT)))
        .doesNotThrowAnyException();
  }

  static java.util.stream.Stream<String> contractMediaTypes() {
    return SupportedMediaTypes.ALL.stream();
  }

  @ParameterizedTest
  @ValueSource(strings = {"image/gif", "application/zip", "application/octet-stream"})
  void validateMediaTypeRejectsTypesOutsideTheContract(String mediaType) {
    assertThatThrownBy(() -> validator.validateMediaType(mediaType))
        .isInstanceOfSatisfying(
            MaterialRejectionException.class,
            e -> assertThat(e.code()).isEqualTo("UNSUPPORTED_MEDIA_TYPE"));
    assertThatThrownBy(() -> validator.validateMediaType(null))
        .isInstanceOf(MaterialRejectionException.class);
  }

  @Test
  void validateDeclaredMaterialSizeEnforcesTheConfiguredCap() {
    long cap = 26_214_400L;
    var sizeValidator = new DocumentUploadValidator(cap);
    assertThatCode(() -> sizeValidator.validateDeclaredMaterialSize(1024L))
        .doesNotThrowAnyException();
    assertThatCode(() -> sizeValidator.validateDeclaredMaterialSize(cap))
        .doesNotThrowAnyException();
    assertThatThrownBy(() -> sizeValidator.validateDeclaredMaterialSize(null))
        .isInstanceOfSatisfying(
            MaterialRejectionException.class,
            e -> assertThat(e.code()).isEqualTo("SIZE_LIMIT_EXCEEDED"));
    assertThatThrownBy(() -> sizeValidator.validateDeclaredMaterialSize(0L))
        .isInstanceOfSatisfying(
            MaterialRejectionException.class,
            e -> assertThat(e.code()).isEqualTo("SIZE_LIMIT_EXCEEDED"));
    assertThatThrownBy(() -> sizeValidator.validateDeclaredMaterialSize(cap + 1))
        .isInstanceOfSatisfying(
            MaterialRejectionException.class,
            e -> assertThat(e.code()).isEqualTo("SIZE_LIMIT_EXCEEDED"));
  }

  @Test
  void anOfficeFileWhoseDetectedTypeIsAnotherOfficeTypeIsInvalid() {
    assertThatThrownBy(
            () -> validator.validateDetectedOfficeType(SupportedMediaTypes.DOCX, SupportedMediaTypes.XLSX))
        .isInstanceOfSatisfying(
            MaterialRejectionException.class, e -> assertThat(e.code()).isEqualTo("INVALID_FILE"));
    assertThatThrownBy(
            () -> validator.validateDetectedOfficeType(SupportedMediaTypes.PPT, SupportedMediaTypes.DOC))
        .isInstanceOf(MaterialRejectionException.class);
  }

  @Test
  void aMatchingUnknownOrGenericDetectedTypeIsAccepted() {
    assertThatCode(() -> {
      validator.validateDetectedOfficeType("Application/VND.ms-excel", SupportedMediaTypes.XLS);
      validator.validateDetectedOfficeType(SupportedMediaTypes.DOCX, null);
      validator.validateDetectedOfficeType(SupportedMediaTypes.DOCX, "application/x-tika-ooxml");
      validator.validateDetectedOfficeType(SupportedMediaTypes.CSV, "text/plain");
      validator.validateDetectedOfficeType(null, SupportedMediaTypes.DOCX);
    }).doesNotThrowAnyException();
  }

  @Test
  void validateDocumentSignatureMatchesTheDeclaredType() {
    byte[] pdf = "%PDF-1.7".getBytes(StandardCharsets.ISO_8859_1);
    byte[] zip = "PK\u0003\u0004docx".getBytes(StandardCharsets.ISO_8859_1);
    byte[] ole2 = {
      (byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1, 0
    };
    byte[] png = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0};
    byte[] jpeg = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0};
    byte[] webp = "RIFF\u0000\u0000\u0000\u0000WEBPVP8 ".getBytes(StandardCharsets.ISO_8859_1);

    assertThatCode(() -> validator.validateDocumentSignature(pdf, SupportedMediaTypes.PDF))
        .doesNotThrowAnyException();
    assertThatCode(() -> validator.validateDocumentSignature(zip, SupportedMediaTypes.DOCX))
        .doesNotThrowAnyException();
    assertThatCode(() -> validator.validateDocumentSignature(zip, SupportedMediaTypes.PPTX))
        .doesNotThrowAnyException();
    assertThatCode(() -> validator.validateDocumentSignature(zip, SupportedMediaTypes.XLSX))
        .doesNotThrowAnyException();
    assertThatCode(() -> validator.validateDocumentSignature(ole2, SupportedMediaTypes.DOC))
        .doesNotThrowAnyException();
    assertThatCode(() -> validator.validateDocumentSignature(ole2, SupportedMediaTypes.XLS))
        .doesNotThrowAnyException();
    assertThatCode(() -> validator.validateDocumentSignature(ole2, SupportedMediaTypes.PPT))
        .doesNotThrowAnyException();
    assertThatCode(() -> validator.validateDocumentSignature(png, "IMAGE/PNG"))
        .doesNotThrowAnyException();
    assertThatCode(() -> validator.validateDocumentSignature(jpeg, SupportedMediaTypes.JPEG))
        .doesNotThrowAnyException();
    assertThatCode(() -> validator.validateDocumentSignature(webp, SupportedMediaTypes.WEBP))
        .doesNotThrowAnyException();
  }

  @Test
  void validateDocumentSignatureRejectsBytesOfAnotherType() {
    byte[] zip = "PK\u0003\u0004docx".getBytes(StandardCharsets.ISO_8859_1);
    byte[] riffWithoutWebp = "RIFF\u0000\u0000\u0000\u0000WAVE".getBytes(StandardCharsets.ISO_8859_1);
    for (Object[] invalid :
        new Object[][] {
          {zip, SupportedMediaTypes.PDF},
          {"%PDF-".getBytes(StandardCharsets.ISO_8859_1), SupportedMediaTypes.DOCX},
          {zip, SupportedMediaTypes.DOC},
          {"GIF89a".getBytes(StandardCharsets.ISO_8859_1), SupportedMediaTypes.PNG},
          {riffWithoutWebp, SupportedMediaTypes.WEBP},
          {"RIFF".getBytes(StandardCharsets.ISO_8859_1), SupportedMediaTypes.WEBP},
          {null, SupportedMediaTypes.PDF},
          {zip, "image/gif"},
          {zip, null}
        }) {
      assertThatThrownBy(
              () -> validator.validateDocumentSignature((byte[]) invalid[0], (String) invalid[1]))
          .isInstanceOfSatisfying(
              MaterialRejectionException.class,
              e -> assertThat(e.code()).isEqualTo("INVALID_FILE"));
    }
  }

  @Test
  void textHasNoSignatureSoItIsNotRejectedByIt() {
    assertThatCode(
            () -> validator.validateDocumentSignature(
                "alumno,nota".getBytes(StandardCharsets.UTF_8), SupportedMediaTypes.CSV))
        .doesNotThrowAnyException();
    assertThatCode(() -> validator.validateDocumentSignature(new byte[] {0, 1}, "Text/Plain"))
        .doesNotThrowAnyException();
    assertThatCode(
            () -> validator.validateDocumentSignature(
                "<html><body><p>texto</p></body></html>".getBytes(StandardCharsets.UTF_8),
                SupportedMediaTypes.HTML))
        .doesNotThrowAnyException();
  }

  @Test
  void validateContentHashRejectsADifferentOrMissingDeclaredHash() {
    String hash = "ab".repeat(32);
    assertThatCode(() -> validator.validateContentHash(hash, hash)).doesNotThrowAnyException();
    assertThatCode(() -> validator.validateContentHash(hash.toUpperCase(java.util.Locale.ROOT), hash))
        .doesNotThrowAnyException();
    assertThatThrownBy(() -> validator.validateContentHash(hash, "cd".repeat(32)))
        .isInstanceOfSatisfying(
            MaterialRejectionException.class,
            e -> assertThat(e.code()).isEqualTo("HASH_MISMATCH"));
    assertThatThrownBy(() -> validator.validateContentHash(null, hash))
        .isInstanceOfSatisfying(
            MaterialRejectionException.class,
            e -> assertThat(e.code()).isEqualTo("HASH_MISMATCH"));
  }

  @Test
  void theRagIngestionKeepsItsOwn25MbCapEvenWhenTheMultipartEdgeAllows50Mb() {
    long ragCap = 26_214_400L;
    var ragValidator = new DocumentUploadValidator(ragCap);

    assertThatCode(() -> ragValidator.validateDeclaredSize(ragCap, "ok.pdf")).doesNotThrowAnyException();
    assertThatThrownBy(() -> ragValidator.validateDeclaredSize(ragCap + 1, "grande.pdf"))
        .isInstanceOf(InvalidDocumentSourceException.class);
    assertThatThrownBy(() -> ragValidator.validateDeclaredSize(50L * 1024 * 1024, "manual.pdf"))
        .isInstanceOf(InvalidDocumentSourceException.class);
  }
}
