package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class DocumentChunkTest {

  @Test
  void testNuevo() {
    UUID courseId = UUID.randomUUID();
    UUID docId = UUID.randomUUID();

    DocumentChunk chunk = DocumentChunk.nuevo(courseId, docId, "doc.pdf", 1, 0, "contenido");

    assertThat(chunk.id()).isNotNull();
    assertThat(chunk.courseCohortId()).isEqualTo(courseId);
    assertThat(chunk.documentId()).isEqualTo(docId);
    assertThat(chunk.documentName()).isEqualTo("doc.pdf");
    assertThat(chunk.pageNumber()).isEqualTo(1);
    assertThat(chunk.chunkIndex()).isEqualTo(0);
    assertThat(chunk.contentText()).isEqualTo("contenido");
    assertThat(chunk.similarityScore()).isZero();
  }

  @Test
  void testIdentityNullValues() {
    assertThatThrownBy(() -> new DocumentChunk.Identity(null, UUID.randomUUID(), UUID.randomUUID()))
        .isInstanceOf(NullPointerException.class)
        .hasMessageContaining("id");
    assertThatThrownBy(() -> new DocumentChunk.Identity(UUID.randomUUID(), null, UUID.randomUUID()))
        .isInstanceOf(NullPointerException.class)
        .hasMessageContaining("courseCohortId");
    assertThatThrownBy(() -> new DocumentChunk.Identity(UUID.randomUUID(), UUID.randomUUID(), null))
        .isInstanceOf(NullPointerException.class)
        .hasMessageContaining("documentId");
  }

  @Test
  void nuevoRejectsNullCohortAndNullDocument() {
    assertThatThrownBy(
            () -> DocumentChunk.nuevo(null, UUID.randomUUID(), "doc.pdf", 1, 0, "contenido"))
        .isInstanceOf(NullPointerException.class)
        .hasMessageContaining("courseCohortId");
    assertThatThrownBy(
            () -> DocumentChunk.nuevo(UUID.randomUUID(), null, "doc.pdf", 1, 0, "contenido"))
        .isInstanceOf(NullPointerException.class)
        .hasMessageContaining("documentId");
  }

  @Test
  void ofRejectsNullIdentity() {
    assertThatThrownBy(
            () ->
                DocumentChunk.of(
                    null,
                    new DocumentChunk.Location("doc.pdf", 1, 0),
                    new DocumentChunk.Content("contenido", 0.0)))
        .isInstanceOf(NullPointerException.class)
        .hasMessageContaining("identity");
  }

  @Test
  void testLocationAllowsNullDocumentNameForRetrievedChunks() {
    DocumentChunk.Location location = new DocumentChunk.Location(null, 3, 1);

    assertThat(location.documentName()).isNull();
    assertThat(location.pageNumber()).isEqualTo(3);
    assertThat(location.chunkIndex()).isEqualTo(1);
  }

  @Test
  void testContentAllowsNullTextForRetrievedChunks() {
    DocumentChunk.Content content = new DocumentChunk.Content(null, 0.0);

    assertThat(content.text()).isNull();
  }
}
