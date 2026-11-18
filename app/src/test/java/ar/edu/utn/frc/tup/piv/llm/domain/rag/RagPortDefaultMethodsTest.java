package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Cobertura de los métodos {@code default} y de las fachadas estáticas de los
 * puertos del dominio RAG. */
class RagPortDefaultMethodsTest {

  private static final UUID ID = UUID.randomUUID();

  private static VectorStorePort recordingStore(List<String> calls) {
    return new VectorStorePort() {
      @Override
      public void indexChunks(
          UUID documentId, List<DocumentChunk> chunks, List<EmbeddingResult> embeddings) {
        calls.add("index");
      }

      @Override
      public void addChunk(DocumentChunk chunk, EmbeddingResult embedding) {
        calls.add("add");
      }

      @Override
      public List<DocumentChunk> searchTopK(
          UUID courseCohortId, List<UUID> documentIds, float[] queryVector, int topK) {
        calls.add("search");
        return List.of();
      }

      @Override
      public List<DocumentChunk> getChunks(UUID documentId) {
        calls.add("get");
        return List.of();
      }

      @Override
      public void deleteChunks(UUID documentId) {
        calls.add("delete");
      }
    };
  }

  @Test
  void vectorStoreDefaultsDelegateToTheBaseSearchAndDropTheSuspectIds() {
    List<String> calls = new ArrayList<>();
    VectorStorePort store = recordingStore(calls);

    store.indexChunks(ID, List.of(), List.of(), Set.of(ID));
    assertThat(store.searchTopKExcludingSuspects(ID, List.of(ID), new float[] {0f}, 3)).isEmpty();

    assertThat(calls).containsExactly("index", "search");
  }

  @Test
  void lexicalSearchAnyTermDefaultDelegatesToTheAllTermsSearch() {
    List<String> calls = new ArrayList<>();
    DocumentChunk chunk = DocumentChunk.nuevo(ID, ID, "d.pdf", 1, 0, "c0");
    LexicalSearchPort port =
        (courseCohortId, documentIds, query, topK) -> {
          calls.add(courseCohortId + "|" + documentIds + "|" + query + "|" + topK);
          return List.of(chunk);
        };

    assertThat(port.searchAnyTermTopK(ID, List.of(ID), "pila cola", 3)).containsExactly(chunk);

    assertThat(calls).containsExactly(ID + "|" + List.of(ID) + "|pila cola|3");
  }

  // Sin índice que los lea, ningún fragmento: el material sale sin limpiar.
  @Test
  void lexicalSearchChunkTextsDefaultIsEmpty() {
    LexicalSearchPort port = (courseCohortId, documentIds, query, topK) -> List.of();

    assertThat(port.chunkTexts(ID, ID, 10)).isEmpty();
  }

  @Test
  void objectStorageNoopPersistsNothing() {
    assertThat(ObjectStoragePort.noop().put(new byte[] {1, 2}, "clave")).isEmpty();
  }

  @Test
  void documentExtractionDefaultsToNoDetectedMediaType() {
    DocumentExtractionPort port = bytes -> new ExtractedDocument(0, List.of(), "");
    assertThat(port.detectMediaType(new byte[] {1})).isNull();
  }

  @Test
  void ocrDefaultsReportTheEngineAsEnabledAndCapabilitiesUnknown() {
    OcrPort ocr =
        new OcrPort() {
          @Override
          public Optional<String> recognize(byte[] pdfBytes, int pageNumber, Duration budget) {
            return Optional.empty();
          }

          @Override
          public Optional<String> recognizeImage(byte[] imageBytes, Duration budget) {
            return Optional.empty();
          }
        };

    assertThat(ocr.recognize(new byte[] {1}, 1)).isEmpty();
    assertThat(ocr.recognizeImage(new byte[] {1})).isEmpty();
    assertThat(ocr.isEnabled()).isTrue();
    assertThat(ocr.available()).isTrue();
    assertThat(ocr.unavailableReason()).isNull();
  }

  @Test
  void materialIndexDefaultDelegationDropsTheSuspectIds() {
    List<String> calls = new ArrayList<>();
    MaterialIndexPort port =
        new MaterialIndexPort() {
          @Override
          public boolean vectorsEnabled() {
            return true;
          }

          @Override
          public void indexChunks(
              UUID documentId, List<DocumentChunk> chunks, List<EmbeddingResult> embeddings) {
            calls.add("index");
          }

          @Override
          public void addChunk(DocumentChunk chunk, EmbeddingResult embedding) {
            calls.add("add");
          }

          @Override
          public void deleteChunks(UUID documentId) {
            calls.add("delete");
          }

          @Override
          public List<DocumentChunk> getChunks(UUID documentId) {
            return List.of();
          }
        };

    port.indexChunks(ID, List.of(), List.of(), Set.of(ID));

    assertThat(calls).containsExactly("index");
  }

  @Test
  void vectorsOnlyFacadeDelegatesDeletionsToTheStore() {
    List<String> calls = new ArrayList<>();
    MaterialIndexPort facade = MaterialIndexPort.vectorsOnly(recordingStore(calls));

    facade.deleteChunks(ID);

    assertThat(facade.vectorsEnabled()).isTrue();
    assertThat(calls).containsExactly("delete");
  }

  @Test
  void vectorStoreDefaultGetChunksPaginatesInFlightList() {
    VectorStorePort store = new VectorStorePort() {
      @Override
      public void indexChunks(UUID documentId, List<DocumentChunk> chunks, List<EmbeddingResult> embeddings) {}

      @Override
      public void addChunk(DocumentChunk chunk, EmbeddingResult embedding) {}

      @Override
      public List<DocumentChunk> searchTopK(UUID courseCohortId, List<UUID> documentIds, float[] queryVector, int topK) {
        return List.of();
      }

      @Override
      public List<DocumentChunk> getChunks(UUID documentId) {
        return List.of(
            DocumentChunk.nuevo(ID, ID, "d.pdf", 1, 0, "c0"),
            DocumentChunk.nuevo(ID, ID, "d.pdf", 1, 1, "c1"),
            DocumentChunk.nuevo(ID, ID, "d.pdf", 1, 2, "c2"));
      }

      @Override
      public void deleteChunks(UUID documentId) {}
    };

    DocumentChunkPage page = store.getChunks(ID, 0, 2);
    assertThat(page.totalElements()).isEqualTo(3L);
    assertThat(page.totalPages()).isEqualTo(2);
    assertThat(page.content()).hasSize(2);

    DocumentChunkPage pageOutOfRange = store.getChunks(ID, 2, 2);
    assertThat(pageOutOfRange.content()).isEmpty();
    assertThat(pageOutOfRange.totalElements()).isEqualTo(3L);

    DocumentChunkPage negativePage = store.getChunks(ID, -1, 2);
    assertThat(negativePage.content()).isEmpty();
    assertThat(negativePage.totalElements()).isEqualTo(3L);
  }

  @Test
  void materialIndexDefaultGetChunksPaginatesInFlightList() {
    MaterialIndexPort index = new MaterialIndexPort() {
      @Override
      public boolean vectorsEnabled() {
        return true;
      }

      @Override
      public void indexChunks(UUID documentId, List<DocumentChunk> chunks, List<EmbeddingResult> embeddings) {}

      @Override
      public void addChunk(DocumentChunk chunk, EmbeddingResult embedding) {}

      @Override
      public void deleteChunks(UUID documentId) {}

      @Override
      public List<DocumentChunk> getChunks(UUID documentId) {
        return List.of(
            DocumentChunk.nuevo(ID, ID, "d.pdf", 1, 0, "c0"),
            DocumentChunk.nuevo(ID, ID, "d.pdf", 1, 1, "c1"));
      }
    };

    DocumentChunkPage page = index.getChunks(ID, 0, 1);
    assertThat(page.totalElements()).isEqualTo(2L);
    assertThat(page.totalPages()).isEqualTo(2);
    assertThat(page.content()).hasSize(1);

    DocumentChunkPage negativePage = index.getChunks(ID, -1, 1);
    assertThat(negativePage.content()).isEmpty();
    assertThat(negativePage.totalElements()).isEqualTo(2L);
  }

  @Test
  void materialIndexMinimalDefaultMethodsDoNotOverflowRecursively() {
    MaterialIndexPort minimalIndex = new MaterialIndexPort() {
      @Override
      public boolean vectorsEnabled() {
        return false;
      }

      @Override
      public void indexChunks(UUID documentId, List<DocumentChunk> chunks, List<EmbeddingResult> embeddings) {}

      @Override
      public void addChunk(DocumentChunk chunk, EmbeddingResult embedding) {}

      @Override
      public void deleteChunks(UUID documentId) {}
    };

    assertThat(minimalIndex.getChunks(ID)).isEmpty();
    DocumentChunkPage page = minimalIndex.getChunks(ID, 0, 10);
    assertThat(page.content()).isEmpty();
    assertThat(page.totalElements()).isZero();
  }
}
