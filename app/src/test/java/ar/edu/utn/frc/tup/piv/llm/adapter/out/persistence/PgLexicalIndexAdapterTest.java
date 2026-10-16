package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class PgLexicalIndexAdapterTest {

  private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
  private final PgLexicalIndexAdapter adapter = new PgLexicalIndexAdapter(jdbc);

  @Test
  void searchReturnsEmptyWhenTheInputsAreIncomplete() {
    assertThat(adapter.searchTopK(null, List.of(UUID.randomUUID()), "consulta", 5)).isEmpty();
    assertThat(adapter.searchTopK(UUID.randomUUID(), null, "consulta", 5)).isEmpty();
    assertThat(adapter.searchTopK(UUID.randomUUID(), List.of(), "consulta", 5)).isEmpty();
    assertThat(adapter.searchTopK(UUID.randomUUID(), List.of(UUID.randomUUID()), null, 5))
        .isEmpty();
    assertThat(adapter.searchTopK(UUID.randomUUID(), List.of(UUID.randomUUID()), "   ", 5))
        .isEmpty();
    assertThat(adapter.searchTopK(UUID.randomUUID(), List.of(UUID.randomUUID()), "consulta", 0))
        .isEmpty();
  }

  @Test
  void indexAndDeleteAreNoOpsForTheGeneratedColumn() {
    // Bajo la Opción B del ADR-025 el artefacto léxico es una columna generada.
    adapter.indexChunks(UUID.randomUUID(), List.of());
    adapter.deleteChunks(UUID.randomUUID());

    verifyNoInteractions(jdbc);
  }
}
