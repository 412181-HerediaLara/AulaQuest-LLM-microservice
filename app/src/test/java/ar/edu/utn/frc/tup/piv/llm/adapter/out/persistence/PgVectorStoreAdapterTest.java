package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

/** Bordes de la recuperación vectorial que no dependen de PostgreSQL. */
class PgVectorStoreAdapterTest {

  private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
  private final RagEmbeddingDiagnostics diagnostics = mock(RagEmbeddingDiagnostics.class);
  private final PgVectorStoreAdapter adapter = new PgVectorStoreAdapter(jdbc, diagnostics);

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
}
