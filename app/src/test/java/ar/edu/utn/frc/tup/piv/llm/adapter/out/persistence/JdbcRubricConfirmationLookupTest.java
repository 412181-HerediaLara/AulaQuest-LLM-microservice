package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

/** El modelo de una corrida que dejó una confirmación, para no repetirla con otro. */
class JdbcRubricConfirmationLookupTest {
  private static final UUID RUN = UUID.randomUUID();

  private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
  private final JdbcRubricConfirmationLookup lookup = new JdbcRubricConfirmationLookup(jdbc);

  @SuppressWarnings("unchecked")
  private void rows(UUID... models) {
    when(jdbc.query(anyString(), any(RowMapper.class), eq(RUN))).thenReturn(Arrays.asList(models));
  }

  @Test
  void theModelOfTheRunIsReturned() {
    UUID model = UUID.randomUUID();
    rows(model);

    assertThat(lookup.deploymentOf(RUN)).contains(model);
  }

  @Test
  void aRunWithoutModelOrWithoutRowsHasNone() {
    rows((UUID) null);
    assertThat(lookup.deploymentOf(RUN)).isEmpty();

    when(jdbc.query(anyString(), any(RowMapper.class), eq(RUN))).thenReturn(List.of());
    assertThat(lookup.deploymentOf(RUN)).isEmpty();
  }
}
