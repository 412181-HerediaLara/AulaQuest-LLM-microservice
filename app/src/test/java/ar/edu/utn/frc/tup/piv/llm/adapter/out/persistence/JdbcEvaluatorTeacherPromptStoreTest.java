package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class JdbcEvaluatorTeacherPromptStoreTest {

  private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
  private final JdbcEvaluatorTeacherPromptStore store = new JdbcEvaluatorTeacherPromptStore(jdbc);
  private final UUID version = UUID.randomUUID();

  @Test
  void readsTheApprovedPromptOrTheTeacherPromptLikeCalibration() {
    stub(Collections.singletonList("Valorar la autonomía"));

    assertThat(store.approvedPromptOf(version)).contains("Valorar la autonomía");
  }

  @Test
  void aBlankOrMissingPromptAddsNothing() {
    stub(List.of(" \n"));
    assertThat(store.approvedPromptOf(version)).isEmpty();

    stub(Collections.singletonList(null));
    assertThat(store.approvedPromptOf(version)).isEmpty();

    stub(List.of());
    assertThat(store.approvedPromptOf(version)).isEmpty();
  }

  private void stub(List<String> rows) {
    when(jdbc.query(contains("coalesce(detailed_prompt, user_prompt)"), any(RowMapper.class),
        eq(version))).thenAnswer(invocation -> rows);
  }
}
