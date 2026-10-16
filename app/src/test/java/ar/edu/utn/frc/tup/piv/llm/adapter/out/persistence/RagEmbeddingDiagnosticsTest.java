package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

/** Diagnóstico de una búsqueda RAG vacía por modelo de embeddings (T6). */
class RagEmbeddingDiagnosticsTest {

  private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
  private final RagEmbeddingDiagnostics diagnostics = new RagEmbeddingDiagnostics(jdbc);

  @Test
  void warnsWhenOnlyForeignEmbeddingsExist() {
    when(jdbc.queryForObject(anyString(), eq(Integer.class), any(Object[].class))).thenReturn(2);

    diagnostics.warnIfNoActiveVectors(UUID.randomUUID(), List.of(UUID.randomUUID()));

    verify(jdbc).queryForObject(anyString(), eq(Integer.class), any(Object[].class));
  }

  @Test
  void staysSilentWhenNothingDependsOnTheModel() {
    when(jdbc.queryForObject(anyString(), eq(Integer.class), any(Object[].class))).thenReturn(0);

    assertThatCode(
            () -> diagnostics.warnIfNoActiveVectors(UUID.randomUUID(), List.of(UUID.randomUUID())))
        .doesNotThrowAnyException();
  }

  @Test
  void neverBreaksTheSearchWhenTheDiagnosticFails() {
    when(jdbc.queryForObject(anyString(), eq(Integer.class), any(Object[].class)))
        .thenThrow(new RuntimeException("sin conexion"));

    assertThatCode(
            () -> diagnostics.warnIfNoActiveVectors(UUID.randomUUID(), List.of(UUID.randomUUID())))
        .doesNotThrowAnyException();
  }
}
