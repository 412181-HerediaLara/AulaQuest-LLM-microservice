package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunkPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.LexicalIndexPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.LexicalLanguage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIndexMode;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort;
import ar.edu.utn.frc.tup.piv.llm.infrastructure.rag.config.RagIndexProperties;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ConfigurableMaterialIndexerTest {

  private final VectorStorePort vectorStore = mock(VectorStorePort.class);
  private final LexicalIndexPort lexicalIndex = mock(LexicalIndexPort.class);
  private final RagMetrics metrics = new RagMetrics();

  private ConfigurableMaterialIndexer indexer(RagIndexMode mode) {
    return new ConfigurableMaterialIndexer(
        vectorStore,
        lexicalIndex,
        new RagIndexProperties(mode.name().toLowerCase(Locale.ROOT), null),
        metrics);
  }

  private ConfigurableMaterialIndexer byLanguage(RagIndexMode mode, boolean enabled) {
    return new ConfigurableMaterialIndexer(
        vectorStore,
        lexicalIndex,
        new RagIndexProperties(mode.name().toLowerCase(Locale.ROOT),
            new RagIndexProperties.Lexical("postgres-fts", enabled)),
        metrics);
  }

  // Registro 2026-11-17: con el interruptor, el material en inglés o portugués se indexa en su
  // idioma.
  @Test
  void withTheSwitchTheDeclaredLanguageReachesTheLexicalIndex() {
    UUID documentId = UUID.randomUUID();

    byLanguage(RagIndexMode.BOTH, true).setLexicalLanguage(documentId, "en");
    byLanguage(RagIndexMode.LEXICAL, true).setLexicalLanguage(documentId, "PT");

    verify(lexicalIndex).setLanguage(documentId, LexicalLanguage.EN);
    verify(lexicalIndex).setLanguage(documentId, LexicalLanguage.PT);
  }

  // Revisión del PR #515: el español también se aplica, para que un documento pueda volver a él
  // si Cursos corrige el idioma; sin idioma u otro idioma, también es español.
  @Test
  void withTheSwitchADocumentCanGoBackToSpanish() {
    UUID documentId = UUID.randomUUID();

    byLanguage(RagIndexMode.BOTH, true).setLexicalLanguage(documentId, "es");
    byLanguage(RagIndexMode.BOTH, true).setLexicalLanguage(documentId, null);
    byLanguage(RagIndexMode.BOTH, true).setLexicalLanguage(documentId, "fr");

    verify(lexicalIndex, times(3)).setLanguage(documentId, LexicalLanguage.ES);
  }

  // Apagado o sin índice léxico: no se toca nada.
  @Test
  void otherwiseTheMaterialStaysInSpanish() {
    UUID documentId = UUID.randomUUID();

    byLanguage(RagIndexMode.BOTH, false).setLexicalLanguage(documentId, "en");
    byLanguage(RagIndexMode.VECTORS, true).setLexicalLanguage(documentId, "en");

    verify(lexicalIndex, never()).setLanguage(any(), any());
  }

  // Revisión del PR #515: el fragmento que se suma después (un diagrama) toma el idioma del
  // documento; apagado, no se toca.
  @Test
  void anAddedChunkTakesTheLanguageOfItsDocumentOnlyWithTheSwitch() {
    UUID documentId = UUID.randomUUID();

    byLanguage(RagIndexMode.BOTH, true).addChunk(chunk(documentId), null);
    verify(lexicalIndex).alignLanguage(documentId);

    UUID other = UUID.randomUUID();
    byLanguage(RagIndexMode.BOTH, false).addChunk(chunk(other), null);
    verify(lexicalIndex, never()).alignLanguage(other);
  }

  private DocumentChunk chunk(UUID documentId) {
    return DocumentChunk.nuevo(UUID.randomUUID(), documentId, "m.pdf", 1, 0, "contenido");
  }

  @Test
  void bothWritesVectorsAndLexical() {
    UUID documentId = UUID.randomUUID();
    DocumentChunk chunk = chunk(documentId);
    ConfigurableMaterialIndexer indexer = indexer(RagIndexMode.BOTH);

    assertThat(indexer.vectorsEnabled()).isTrue();
    indexer.indexChunks(documentId, List.of(chunk), null);

    verify(vectorStore).indexChunks(documentId, List.of(chunk), null, Set.of());
    verify(lexicalIndex).indexChunks(documentId, List.of(chunk));
  }

  @Test
  void lexicalDisablesEmbeddingsButStillWritesRows() {
    UUID documentId = UUID.randomUUID();
    DocumentChunk chunk = chunk(documentId);
    ConfigurableMaterialIndexer indexer = indexer(RagIndexMode.LEXICAL);

    assertThat(indexer.vectorsEnabled()).isFalse();
    indexer.indexChunks(documentId, List.of(chunk), null);

    // La fila se escribe igual (materializa el tsvector) y el índice léxico se mantiene.
    verify(vectorStore).indexChunks(documentId, List.of(chunk), null, Set.of());
    verify(lexicalIndex).indexChunks(documentId, List.of(chunk));
  }

  @Test
  void vectorsModeSkipsTheLexicalIndex() {
    UUID documentId = UUID.randomUUID();
    DocumentChunk chunk = chunk(documentId);
    ConfigurableMaterialIndexer indexer = indexer(RagIndexMode.VECTORS);

    indexer.indexChunks(documentId, List.of(chunk), null);

    verify(vectorStore).indexChunks(documentId, List.of(chunk), null, Set.of());
    verify(lexicalIndex, never()).indexChunks(any(), anyList());
  }

  @Test
  void addChunkRoutesToBothStores() {
    UUID documentId = UUID.randomUUID();
    DocumentChunk chunk = chunk(documentId);
    ConfigurableMaterialIndexer indexer = indexer(RagIndexMode.BOTH);

    indexer.addChunk(chunk, null);

    verify(vectorStore).addChunk(chunk, null);
    verify(lexicalIndex).indexChunks(documentId, List.of(chunk));
  }

  @Test
  void addChunkSkipsLexicalInVectorsMode() {
    DocumentChunk chunk = chunk(UUID.randomUUID());
    ConfigurableMaterialIndexer indexer = indexer(RagIndexMode.VECTORS);

    indexer.addChunk(chunk, null);

    verify(vectorStore).addChunk(chunk, null);
    verifyNoInteractions(lexicalIndex);
  }

  @Test
  void deleteChunksRoutesToBothStores() {
    UUID documentId = UUID.randomUUID();
    ConfigurableMaterialIndexer indexer = indexer(RagIndexMode.BOTH);

    indexer.deleteChunks(documentId);

    verify(vectorStore).deleteChunks(documentId);
    verify(lexicalIndex).deleteChunks(documentId);
  }

  @Test
  void getChunksDelegatesToTheVectorStore() {
    UUID documentId = UUID.randomUUID();
    List<DocumentChunk> chunks = List.of(chunk(documentId));
    when(vectorStore.getChunks(documentId)).thenReturn(chunks);
    ConfigurableMaterialIndexer indexer = indexer(RagIndexMode.BOTH);

    assertThat(indexer.getChunks(documentId)).isSameAs(chunks);
    assertThat(indexer.mode()).isEqualTo(RagIndexMode.BOTH);
  }

  @Test
  void getChunksWithPaginationDelegatesToTheVectorStore() {
    UUID documentId = UUID.randomUUID();
    DocumentChunkPage page = DocumentChunkPage.of(List.of(chunk(documentId)), 0, 10, 1L);
    when(vectorStore.getChunks(documentId, 0, 10)).thenReturn(page);
    ConfigurableMaterialIndexer indexer = indexer(RagIndexMode.BOTH);

    assertThat(indexer.getChunks(documentId, 0, 10)).isSameAs(page);
  }
}
