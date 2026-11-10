package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class VersionedSkillRepositoryLatestTest {
  @Test
  void familyVersionAllocationUsesTransactionScopedDatabaseLock() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    new VersionedSkillRepository(jdbc, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope()).lockVersionFamily("key");

    org.mockito.ArgumentCaptor<String> sql = org.mockito.ArgumentCaptor.forClass(String.class);
    verify(jdbc).queryForList(sql.capture(), eq("llm:skill-version:key"));
    org.assertj.core.api.Assertions.assertThat(sql.getValue())
        .contains("pg_advisory_xact_lock", "hashtextextended");
  }

  @Test
  void latestVersionUsesSingleRowDescendingQuery() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    when(jdbc.query(anyString(), any(RowMapper.class), eq(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID), eq("key"))).thenReturn(List.of());

    new VersionedSkillRepository(jdbc, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope()).findLatestVersion("key");

    org.mockito.ArgumentCaptor<String> sql = org.mockito.ArgumentCaptor.forClass(String.class);
    verify(jdbc).query(sql.capture(), any(RowMapper.class), eq(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID), eq("key"));
    org.assertj.core.api.Assertions.assertThat(sql.getValue())
        .contains("order by v.version_number desc", "limit 1");
  }
}
