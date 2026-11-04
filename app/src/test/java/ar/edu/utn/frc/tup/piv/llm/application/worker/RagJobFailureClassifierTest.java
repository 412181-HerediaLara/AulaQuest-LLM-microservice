package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.CourseContentException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentPasswordProtectedException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.HtmlExtractionException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.IngestionQualityBelowThresholdException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.InvalidDocumentSourceException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialFailureDiagnostic;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialIndexingFailureReason;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialRejectionException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ObjectDownloadException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.QualityReport;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryExtractionException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TranscriptBlockedException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TranscriptNotFoundException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RagJobFailureClassifierTest {
  private final RagJobFailureClassifier classifier = new RagJobFailureClassifier();

  @Test
  void aBlockedTranscriptIsTransientAndReportsItsCode() {
    TranscriptBlockedException failure = new TranscriptBlockedException("track vacío");

    assertThat(classifier.isTransient(failure)).isTrue();
    assertThat(classifier.lastErrorCode(failure))
        .isEqualTo(RagIngestionJobWorker.TRANSCRIPT_BLOCKED);
    assertThat(RagJobFailureClassifier.stableDetails(failure))
        .isEqualTo(RagIngestionJobWorker.TRANSCRIPT_BLOCKED);
  }

  @Test
  void aMissingTranscriptIsPermanent() {
    TranscriptNotFoundException failure = new TranscriptNotFoundException("http://v");

    assertThat(classifier.isTransient(failure)).isFalse();
    assertThat(classifier.lastErrorCode(failure))
        .isEqualTo(RagIngestionJobWorker.TRANSCRIPT_UNAVAILABLE);
  }

  @Test
  void anExhaustedBlockedTranscriptKeepsItsCode() {
    assertThat(RagJobFailureClassifier.exhaustedDetails(new TranscriptBlockedException("x")))
        .isEqualTo(RagIngestionJobWorker.TRANSCRIPT_BLOCKED);
  }

  @Test
  void isTranscriptBlockedWalksTheCauseChain() {
    RuntimeException wrapped =
        new RuntimeException("outer", new TranscriptBlockedException("track vacío"));

    assertThat(RagJobFailureClassifier.isTranscriptBlocked(wrapped)).isTrue();
    assertThat(
            RagJobFailureClassifier.isTranscriptBlocked(new TranscriptNotFoundException("http://v")))
        .isFalse();
  }

  @Test
  void passwordProtectedDocumentDiagnostics() {
    DocumentPasswordProtectedException failure =
        new DocumentPasswordProtectedException("El archivo esta protegido con contrasena");

    MaterialFailureDiagnostic diagnostic = RagJobFailureClassifier.diagnosticFor(failure);
    assertThat(diagnostic.reason()).isEqualTo(MaterialIndexingFailureReason.INVALID_FILE.name());
    assertThat(diagnostic.subReason()).isEqualTo("DOCUMENT_PASSWORD_PROTECTED");
    assertThat(diagnostic.humanHint()).contains("contraseña");

    InvalidDocumentSourceException wrapped =
        new InvalidDocumentSourceException("El archivo esta protegido con contrasena. Subi una copia");
    MaterialFailureDiagnostic diagWrapped = RagJobFailureClassifier.diagnosticFor(wrapped);
    assertThat(diagWrapped.subReason()).isEqualTo("DOCUMENT_PASSWORD_PROTECTED");
  }

  @Test
  void transcriptUnavailableDiagnostics() {
    TranscriptNotFoundException failure = new TranscriptNotFoundException("http://youtube.com/v");
    MaterialFailureDiagnostic diagnostic = RagJobFailureClassifier.diagnosticFor(failure);

    assertThat(diagnostic.reason()).isEqualTo(MaterialIndexingFailureReason.INVALID_FILE.name());
    assertThat(diagnostic.subReason()).isEqualTo("TRANSCRIPT_UNAVAILABLE");
    assertThat(diagnostic.humanHint()).contains("subtítulos");
  }

  @Test
  void imageWithoutTextDiagnostics() {
    QualityReport report =
        new QualityReport(UUID.randomUUID(), UUID.randomUUID(), "mat-1", 1, 5, 0.0, 0.0, 5, 0, false, null);
    IngestionQualityBelowThresholdException failure =
        new IngestionQualityBelowThresholdException(report, List.of("NO_INDEXABLE_CHUNKS"));

    MaterialFailureDiagnostic diagnostic = RagJobFailureClassifier.diagnosticFor(failure);
    assertThat(diagnostic.reason()).isEqualTo(MaterialIndexingFailureReason.QUALITY_CHECK_FAILED.name());
    assertThat(diagnostic.subReason()).isEqualTo("IMAGE_WITHOUT_TEXT");
    assertThat(diagnostic.humanHint()).contains("texto legible");
  }

  @Test
  void sourceUnreachableDiagnostics() {
    ObjectDownloadException notFound = new ObjectDownloadException("http://s3/missing", 404);
    MaterialFailureDiagnostic diag1 = RagJobFailureClassifier.diagnosticFor(notFound);
    assertThat(diag1.reason()).isEqualTo(MaterialIndexingFailureReason.OBJECT_NOT_FOUND.name());
    assertThat(diag1.subReason()).isEqualTo("SOURCE_UNREACHABLE");

    HtmlExtractionException serverError = new HtmlExtractionException("http://example.com", 500);
    MaterialFailureDiagnostic diag2 = RagJobFailureClassifier.diagnosticFor(serverError);
    assertThat(diag2.reason()).isEqualTo(MaterialIndexingFailureReason.OBJECT_NOT_FOUND.name());
    assertThat(diag2.subReason()).isEqualTo("SOURCE_UNREACHABLE");

    RepositoryExtractionException repoNotFound = new RepositoryExtractionException("repo", 404);
    MaterialFailureDiagnostic diag3 = RagJobFailureClassifier.diagnosticFor(repoNotFound);
    assertThat(diag3.reason()).isEqualTo(MaterialIndexingFailureReason.OBJECT_NOT_FOUND.name());
    assertThat(diag3.subReason()).isEqualTo("SOURCE_UNREACHABLE");

    CourseContentException contentDown = new CourseContentException("content", 503, "Down");
    MaterialFailureDiagnostic diag4 = RagJobFailureClassifier.diagnosticFor(contentDown);
    assertThat(diag4.reason()).isEqualTo(MaterialIndexingFailureReason.OBJECT_NOT_FOUND.name());
    assertThat(diag4.subReason()).isEqualTo("SOURCE_UNREACHABLE");
  }

  @Test
  void sourceAccessDeniedDiagnostics() {
    HtmlExtractionException denied = new HtmlExtractionException("http://example.com/protected", 403);
    MaterialFailureDiagnostic diag1 = RagJobFailureClassifier.diagnosticFor(denied);
    assertThat(diag1.reason()).isEqualTo(MaterialIndexingFailureReason.OBJECT_ACCESS_DENIED.name());
    assertThat(diag1.subReason()).isEqualTo("SOURCE_ACCESS_DENIED");
    assertThat(diag1.humanHint()).contains("denegado");

    ObjectDownloadException expired = new ObjectDownloadException("http://s3/expired", 401);
    MaterialFailureDiagnostic diag2 = RagJobFailureClassifier.diagnosticFor(expired);
    assertThat(diag2.reason()).isEqualTo(MaterialIndexingFailureReason.OBJECT_ACCESS_DENIED.name());
    assertThat(diag2.subReason()).isEqualTo("SOURCE_ACCESS_DENIED");

    RepositoryExtractionException repoForbidden = new RepositoryExtractionException("repo", 403);
    MaterialFailureDiagnostic diag3 = RagJobFailureClassifier.diagnosticFor(repoForbidden);
    assertThat(diag3.reason()).isEqualTo(MaterialIndexingFailureReason.OBJECT_ACCESS_DENIED.name());
    assertThat(diag3.subReason()).isEqualTo("SOURCE_ACCESS_DENIED");
  }

  @Test
  void materialRejectionDiagnostics() {
    MaterialRejectionException rejection =
        new MaterialRejectionException(
            "INVALID_FILE", "CODE_FILE_MINIFIED", "Archivo minificado", "Línea muy larga");

    MaterialFailureDiagnostic diagnostic = RagJobFailureClassifier.diagnosticFor(rejection);
    assertThat(diagnostic.reason()).isEqualTo(MaterialIndexingFailureReason.INVALID_FILE.name());
    assertThat(diagnostic.subReason()).isEqualTo("CODE_FILE_MINIFIED");
    assertThat(diagnostic.humanHint()).isEqualTo("Archivo minificado");
  }

  @Test
  void diagnosticFromDetailsCoversAllTaxonomies() {
    assertThat(RagJobFailureClassifier.diagnosticFromDetails("PPT_SLIDES_LOW_TEXT", null).subReason())
        .isEqualTo("PPT_SLIDES_LOW_TEXT");
    assertThat(RagJobFailureClassifier.diagnosticFromDetails("SPA_REQUIRES_JAVASCRIPT", null).subReason())
        .isEqualTo("SPA_REQUIRES_JAVASCRIPT");
    assertThat(RagJobFailureClassifier.diagnosticFromDetails("SPREADSHEET_UNRESOLVED_FORMULAS", null).subReason())
        .isEqualTo("SPREADSHEET_UNRESOLVED_FORMULAS");
    assertThat(RagJobFailureClassifier.diagnosticFromDetails("TABULAR_DATA_NO_TEXT", null).subReason())
        .isEqualTo("TABULAR_DATA_NO_TEXT");
    assertThat(RagJobFailureClassifier.diagnosticFromDetails("SECTION_EMPTY_OR_DRAFT", null).subReason())
        .isEqualTo("SECTION_EMPTY_OR_DRAFT");
    assertThat(RagJobFailureClassifier.diagnosticFromDetails("HASH_MISMATCH", null).subReason())
        .isEqualTo("HASH_MISMATCH");
    assertThat(RagJobFailureClassifier.diagnosticFromDetails("SIZE_LIMIT_EXCEEDED", null).subReason())
        .isEqualTo("SIZE_LIMIT_EXCEEDED");
    assertThat(RagJobFailureClassifier.diagnosticFromDetails("UNSUPPORTED_MEDIA_TYPE", null).subReason())
        .isEqualTo("UNSUPPORTED_MEDIA_TYPE");
    assertThat(RagJobFailureClassifier.diagnosticFromDetails("DIAGRAM_WITHOUT_TEXT", null).subReason())
        .isEqualTo("DIAGRAM_WITHOUT_TEXT");
    assertThat(RagJobFailureClassifier.diagnosticFromDetails("VIDEO_DISABLED", null).subReason())
        .isEqualTo("VIDEO_DISABLED");
    assertThat(RagJobFailureClassifier.diagnosticFromDetails(null, null).subReason())
        .isEqualTo("EMBEDDING_UNAVAILABLE");
    assertThat(RagJobFailureClassifier.diagnosticFromDetails("UNKNOWN_CUSTOM", "Mensaje custom").humanHint())
        .isEqualTo("Mensaje custom");
  }

  @Test
  void nullAndEmbeddingFailureDiagnostics() {
    assertThat(RagJobFailureClassifier.diagnosticFor(null).subReason())
        .isEqualTo("UNKNOWN_ERROR");

    var embConfig = new ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingConfigurationException("Servicio caido");
    assertThat(RagJobFailureClassifier.diagnosticFor(embConfig).subReason())
        .isEqualTo("EMBEDDING_UNAVAILABLE");

    var simpleRejection = new MaterialRejectionException("SIZE_LIMIT_EXCEEDED", "Archivo demasiado grande");
    assertThat(RagJobFailureClassifier.diagnosticFor(simpleRejection).subReason())
        .isEqualTo("SIZE_LIMIT_EXCEEDED");
  }
}
