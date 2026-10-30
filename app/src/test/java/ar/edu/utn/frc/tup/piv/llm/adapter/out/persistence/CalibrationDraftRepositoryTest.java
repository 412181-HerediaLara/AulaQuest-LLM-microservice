package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class CalibrationDraftRepositoryTest {
  @Test
  void emptySelectionIsPresentForExistingDraft() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    UUID draftId = UUID.randomUUID();
    when(jdbc.queryForObject(anyString(), eq(Boolean.class), eq(draftId))).thenReturn(true);
    when(jdbc.query(anyString(), any(RowMapper.class), eq(draftId))).thenReturn(java.util.List.of());

    var selection = new CalibrationDraftRepository(jdbc,
        new ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext("off")).findResourceSelection(draftId);

    assertThat(selection).isPresent();
    assertThat(selection.orElseThrow().skillVersionIds()).isEmpty();
    assertThat(selection.orElseThrow().rubricVersionId()).isNull();
  }
}
