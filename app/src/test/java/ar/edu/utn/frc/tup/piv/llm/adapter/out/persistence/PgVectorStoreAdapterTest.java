package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunkPage;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

/** Bordes de la recuperación vectorial que no dependen de PostgreSQL. */
class PgVectorStoreAdapterTest {

  private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
  private final RagEmbeddingDiagnostics diagnostics = mock(RagEmbeddingDiagnostics.class);
  private final PgVectorStoreAdapter adapter = new PgVectorStoreAdapter(jdbc, diagnostics, SectionAvailabilityFilter.disabled());

  @Test
  void aNonPositiveTopKReturnsEmptyWithoutQuerying() {
    UUID cohort = UUID.randomUUID();
    List<UUID> docs = List.of(UUID.randomUUID());
    float[] vector = {0.1f, 0.2f};

    // Un LIMIT negativo haría fallar la consulta en PostgreSQL; la búsqueda
    // léxica ya devuelve vacío para estos valores y la vectorial la acompaña.
    assertThat(adapter.searchTopK(cohort, docs, vector, 0)).isEmpty();
    assertThat(adapter.searchTopK(cohort, docs, vector, -5)).isEmpty();
    assertThat(adapter.searchTopKExcludingSuspects(cohort, docs, vector, 0)).isEmpty();

    verifyNoInteractions(jdbc, diagnostics);
  }

  @Test
  void getChunksReturnsEmptyPageWhenDocumentHasNoChunks() {
    UUID documentId = UUID.randomUUID();
    when(jdbc.queryForObject(anyString(), eq(Long.class), eq(documentId))).thenReturn(0L);

    DocumentChunkPage page = adapter.getChunks(documentId, 0, 50);

    assertThat(page.content()).isEmpty();
    assertThat(page.page()).isZero();
    assertThat(page.size()).isEqualTo(50);
    assertThat(page.totalElements()).isZero();
    assertThat(page.totalPages()).isZero();
  }

  @Test
  void getChunksReturnsEmptyPageWhenPageExceedsTotalElements() {
    UUID documentId = UUID.randomUUID();
    when(jdbc.queryForObject(anyString(), eq(Long.class), eq(documentId))).thenReturn(10L);

    DocumentChunkPage page = adapter.getChunks(documentId, 2, 5);

    assertThat(page.content()).isEmpty();
    assertThat(page.page()).isEqualTo(2);
    assertThat(page.size()).isEqualTo(5);
    assertThat(page.totalElements()).isEqualTo(10L);
    assertThat(page.totalPages()).isEqualTo(2);
  }

  @Test
  void getChunksReturnsEmptyPageWhenSizeIsNonPositive() {
    UUID documentId = UUID.randomUUID();
    when(jdbc.queryForObject(anyString(), eq(Long.class), eq(documentId))).thenReturn(10L);

    DocumentChunkPage page = adapter.getChunks(documentId, 0, 0);

    assertThat(page.content()).isEmpty();
    assertThat(page.totalElements()).isEqualTo(10L);
  }

  @Test
  void getChunksReturnsEmptyPageWhenPageIsNegative() {
    UUID documentId = UUID.randomUUID();
    when(jdbc.queryForObject(anyString(), eq(Long.class), eq(documentId))).thenReturn(10L);

    DocumentChunkPage page = adapter.getChunks(documentId, -1, 10);

    assertThat(page.content()).isEmpty();
    assertThat(page.page()).isEqualTo(-1);
    assertThat(page.totalElements()).isEqualTo(10L);
  }

  @Test
  @SuppressWarnings("unchecked")
  void getChunksQueriesWithCorrectLimitAndOffset() {
    UUID documentId = UUID.randomUUID();
    when(jdbc.queryForObject(anyString(), eq(Long.class), eq(documentId))).thenReturn(25L);
    DocumentChunk chunk =
        DocumentChunk.of(
            new DocumentChunk.Identity(UUID.randomUUID(), UUID.randomUUID(), documentId),
            new DocumentChunk.Location("test.pdf", 1, 10),
            new DocumentChunk.Content("texto", 0.0));
    when(jdbc.query(anyString(), any(RowMapper.class), eq(documentId), eq(10), eq(10)))
        .thenReturn(List.of(chunk));

    DocumentChunkPage page = adapter.getChunks(documentId, 1, 10);

    verify(jdbc).query(
        argThat(sql -> sql.contains("order by c.chunk_index asc, c.id asc limit ? offset ?")),
        any(RowMapper.class), eq(documentId), eq(10), eq(10));
    assertThat(page.content()).containsExactly(chunk);
    assertThat(page.page()).isEqualTo(1);
    assertThat(page.size()).isEqualTo(10);
    assertThat(page.totalElements()).isEqualTo(25L);
    assertThat(page.totalPages()).isEqualTo(3);
  }
}
