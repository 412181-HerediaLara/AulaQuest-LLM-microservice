package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RagDomainRecordsTest {

  @Test
  void diagramDecodeResultVacioProducesDefaultValues() {
    var vacio = DiagramDecodeResult.vacio(3);
    assertThat(vacio.imageIndex()).isEqualTo(3);
    assertThat(vacio.pageNumber()).isEqualTo(1);
    assertThat(vacio.classification().tipoDiagrama())
        .isEqualTo(DiagramDecodeResult.TIPO_DESCONOCIDO);
    assertThat(vacio.classification().tituloDetectado()).contains("no identificada");
    assertThat(vacio.mermaidCode()).contains("graph TD");
    assertThat(vacio.elementosEncontrados()).isEmpty();
  }

  @Test
  void ragDocumentRecordHoldsAttributesCorrectly() {
    UUID docId = UUID.randomUUID();
    UUID courseId = UUID.randomUUID();
    OffsetDateTime now = OffsetDateTime.now();
    var doc =
        new RagDocument(
            new RagDocument.Identity(docId, courseId, now),
            new RagDocument.Metadata("manual.pdf", 1024L, 5, 10, "preview..."),
            new RagDocument.Lifecycle(true));

    assertThat(doc.id()).isEqualTo(docId);
    assertThat(doc.courseCohortId()).isEqualTo(courseId);
    assertThat(doc.fileName()).isEqualTo("manual.pdf");
    assertThat(doc.fileSizeBytes()).isEqualTo(1024L);
    assertThat(doc.pageCount()).isEqualTo(5);
    assertThat(doc.chunkCount()).isEqualTo(10);
    assertThat(doc.uploadedAt()).isEqualTo(now);
    assertThat(doc.previewText()).isEqualTo("preview...");
    assertThat(doc.active()).isTrue();
  }

  @Test
  void retireMarksTheDocumentInactiveKeepingEverythingElse() {
    var doc =
        new RagDocument(
            new RagDocument.Identity(UUID.randomUUID(), UUID.randomUUID(), OffsetDateTime.now()),
            new RagDocument.Metadata("manual.pdf", 1024L, 5, 10, "preview..."),
            new RagDocument.Lifecycle(true));

    RagDocument retired = doc.retire();

    assertThat(retired.active()).isFalse();
    assertThat(retired.id()).isEqualTo(doc.id());
    assertThat(retired.courseCohortId()).isEqualTo(doc.courseCohortId());
    assertThat(retired.fileName()).isEqualTo(doc.fileName());
    assertThat(retired.chunkCount()).isEqualTo(doc.chunkCount());
    assertThat(retired.uploadedAt()).isEqualTo(doc.uploadedAt());
    assertThat(doc.active()).as("el record original es inmutable").isTrue();
  }

  @Test
  void retireIsIdempotent() {
    var doc =
        new RagDocument(
            new RagDocument.Identity(UUID.randomUUID(), UUID.randomUUID(), OffsetDateTime.now()),
            new RagDocument.Metadata("manual.pdf", 1024L, 5, 10, "preview..."),
            new RagDocument.Lifecycle(true));

    RagDocument once = doc.retire();
    RagDocument twice = once.retire();

    assertThat(twice).isEqualTo(once);
    assertThat(twice.active()).isFalse();
  }

  @Test
  void belongsToOnlyMatchesItsOwnCohort() {
    UUID cohort = UUID.randomUUID();
    var doc =
        new RagDocument(
            new RagDocument.Identity(UUID.randomUUID(), cohort, OffsetDateTime.now()),
            new RagDocument.Metadata("manual.pdf", 1024L, 5, 10, "preview..."),
            new RagDocument.Lifecycle(true));

    assertThat(doc.belongsTo(cohort)).isTrue();
    assertThat(doc.belongsTo(UUID.randomUUID())).isFalse();
    assertThat(doc.belongsTo(null)).isFalse();
  }

  @Test
  void ExtractedDocumentAndChunkHoldValues() {
    var page = new ExtractedPage(1, "Texto extraído");
    var pdf = new ExtractedDocument(1, List.of(page), "Texto extraído");
    assertThat(pdf.totalPages()).isEqualTo(1);
    assertThat(pdf.pages()).hasSize(1);
    assertThat(pdf.fullText()).isEqualTo("Texto extraído");

    UUID chunkDocId = UUID.randomUUID();
    var chunk = DocumentChunk.nuevo(UUID.randomUUID(), chunkDocId, "doc.pdf", 1, 0, "Contenido chunk");
    assertThat(chunk.documentId()).isEqualTo(chunkDocId);
    assertThat(chunk.documentName()).isEqualTo("doc.pdf");
    assertThat(chunk.chunkIndex()).isZero();
    assertThat(chunk.pageNumber()).isEqualTo(1);
    assertThat(chunk.contentText()).isEqualTo("Contenido chunk");
    assertThat(chunk.similarityScore()).isZero();

    var scoredChunk = chunk.conSimilitud(0.92);
    assertThat(scoredChunk.similarityScore()).isEqualTo(0.92);

    var img = new ImageDetection(1, 2, new ImageDetection.Size(800, 600), "PNG", "base64...", "Hint");
    assertThat(img.imageIndex()).isEqualTo(1);
    assertThat(img.pageNumber()).isEqualTo(2);
    assertThat(img.size().width()).isEqualTo(800);
    assertThat(img.size().height()).isEqualTo(600);
    assertThat(img.format()).isEqualTo("PNG");
    assertThat(img.titleHint()).isEqualTo("Hint");
  }

  @Test
  void aPageWithoutSignalsFallsBackToTheNeutralValue() {
    var page = new ExtractedPage(2, "texto", null);
    assertThat(page.signals()).isEqualTo(PageSignals.NONE);
  }

  @Test
  void anExtractedTableValidatesItsInvariants() {
    assertThatThrownBy(() -> new ExtractedTable(0, List.of(List.of("a")), "| a |"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("pageNumber");
    assertThatThrownBy(() -> new ExtractedTable(1, List.of(List.of("a")), null))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("markdown");

    var table = new ExtractedTable(1, List.of(List.of("a", "b"), List.of("c", "d")), "| a | b |");
    assertThat(table.columnCount()).isEqualTo(2);
  }

  @Test
  void allRagValueObjectsExposeTheirGroupedFields() {
    UUID id = UUID.randomUUID();
    UUID documentId = UUID.randomUUID();
    var identity = new DocumentChunk.Identity(id, UUID.randomUUID(), documentId);
    var location = new DocumentChunk.Location("doc.pdf", 4, 2);
    var content = new DocumentChunk.Content("texto", 0.75);
    assertThat(identity.id()).isEqualTo(id);
    assertThat(identity.documentId()).isEqualTo(documentId);
    assertThat(location.documentName()).isEqualTo("doc.pdf");
    assertThat(location.pageNumber()).isEqualTo(4);
    assertThat(location.chunkIndex()).isEqualTo(2);
    assertThat(content.text()).isEqualTo("texto");
    assertThat(content.similarityScore()).isEqualTo(0.75);

    var chunk = DocumentChunk.of(identity, location, content);
    assertThat(chunk.toString()).contains("doc.pdf");
    assertThat(chunk).isEqualTo(chunk);
    assertThat(chunk.hashCode()).isEqualTo(chunk.hashCode());
    assertThat(chunk).isNotEqualTo(DocumentChunk.nuevo(UUID.randomUUID(), documentId, "other.pdf", 4, 2, "texto"));

    var page = new ExtractedPage(4, "página");
    assertThat(page.pageNumber()).isEqualTo(4);
    assertThat(page.text()).isEqualTo("página");
    var pdf = new ExtractedDocument(4, List.of(page), "página");
    assertThat(pdf.totalPages()).isEqualTo(4);
    assertThat(pdf.pages()).containsExactly(page);
    assertThat(pdf.fullText()).isEqualTo("página");

    var size = new ImageDetection.Size(10, 20);
    var image = new ImageDetection(3, 4, size, "jpeg", "data", "título");
    assertThat(image.imageIndex()).isEqualTo(3);
    assertThat(image.pageNumber()).isEqualTo(4);
    assertThat(image.size()).isEqualTo(size);
    assertThat(image.format()).isEqualTo("jpeg");
    assertThat(image.base64Data()).isEqualTo("data");
    assertThat(image.titleHint()).isEqualTo("título");
    assertThat(size.width()).isEqualTo(10);
    assertThat(size.height()).isEqualTo(20);

    var classification = new DiagramDecodeResult.DiagramClassification("flujo", "FLOWCHART");
    var decoded =
        new DiagramDecodeResult(3, 4, classification, "interpreta", "graph TD", List.of("A"));
    assertThat(decoded.imageIndex()).isEqualTo(3);
    assertThat(decoded.pageNumber()).isEqualTo(4);
    assertThat(decoded.classification()).isEqualTo(classification);
    assertThat(decoded.interpretacion()).isEqualTo("interpreta");
    assertThat(decoded.mermaidCode()).isEqualTo("graph TD");
    assertThat(decoded.elementosEncontrados()).containsExactly("A");
    assertThat(classification.tituloDetectado()).isEqualTo("flujo");
    assertThat(classification.tipoDiagrama()).isEqualTo("FLOWCHART");
  }

  @Test
  void sectionContentAndFormatBehaveAccordingToDomainInvariants() {
    var contentHtml = SectionContent.of("<p>Hola</p>", "HTML");
    assertThat(contentHtml).isNotNull();
    assertThat(contentHtml.format()).isEqualTo(SectionContent.Format.HTML);
    assertThat(contentHtml.text()).isEqualTo("<p>Hola</p>");

    var contentMd = SectionContent.of("# Titulo", "markdown");
    assertThat(contentMd).isNotNull();
    assertThat(contentMd.format()).isEqualTo(SectionContent.Format.MARKDOWN);

    assertThat(SectionContent.of(null, "HTML")).isNull();
    assertThat(SectionContent.of("Texto", null)).isNull();

    assertThatThrownBy(() -> SectionContent.Format.fromString("PDF"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("no soportado");

    assertThatThrownBy(() -> SectionContent.Format.fromString("   "))
        .isInstanceOf(IllegalArgumentException.class);

    assertThatThrownBy(() -> new SectionContent(null, "Texto"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void ragIngestionJobValidatesInvariantsAndReportsSectionContentStatus() {
    var identity = new RagIngestionJob.Identity(UUID.randomUUID(), UUID.randomUUID());
    var source = new RagIngestionJob.Source(
        "sec-1", SourceType.SECTION, null, null, 1,
        new RagIngestionJob.Correlation("trace", "req"));
    var progress = new RagIngestionJob.Progress(
        RagJobState.QUEUED, 0, null, null, OffsetDateTime.now(), OffsetDateTime.now());

    var jobWithContent = new RagIngestionJob(identity, source, progress, SectionContent.of("Texto", "HTML"));
    assertThat(jobWithContent.isSection()).isTrue();
    assertThat(jobWithContent.hasSectionContent()).isTrue();
    assertThat(jobWithContent.inlineContent()).isEqualTo("Texto");
    assertThat(jobWithContent.inlineFormat()).isEqualTo("HTML");

    var jobWithoutContent = new RagIngestionJob(identity, source, progress, null);
    assertThat(jobWithoutContent.hasSectionContent()).isFalse();
    assertThat(jobWithoutContent.inlineContent()).isNull();

    assertThatThrownBy(() -> new RagIngestionJob(null, source, progress, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new RagIngestionJob(identity, null, progress, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new RagIngestionJob(identity, source, null, null))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
