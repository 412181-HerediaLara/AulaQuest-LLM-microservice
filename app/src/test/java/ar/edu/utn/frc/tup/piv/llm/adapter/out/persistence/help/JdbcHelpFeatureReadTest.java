package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.help;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManual;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpSourceFormat;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpScope;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;

/** Consultas de lectura de guías: audiencia, estado y manual preferido, sin traer el PDF. */
class JdbcHelpFeatureReadTest {

  private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
  private final UUID org = UUID.randomUUID();

  @Test
  @SuppressWarnings("unchecked")
  void purposesFilterByAudienceActiveStatusAndPreferredManualInOneQuery() throws SQLException {
    var repo = new JdbcHelpManualChunkRepository(jdbc);
    ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
    ArgumentCaptor<RowCallbackHandler> handler = ArgumentCaptor.forClass(RowCallbackHandler.class);

    Map<String, String> result = repo.listFeaturePurposes(HelpAudience.ADMIN, org);

    verify(jdbc).query(sql.capture(), handler.capture(), eq("ADMIN"), eq(org), eq("ADMIN"), eq(org));
    assertThat(sql.getValue()).contains("m.status = 'ACTIVE'", "m.audience = ?", "p.organization_id IS NULL",
        "ORDER BY (p.organization_id IS NULL) LIMIT 1", "c.block_type = 'LOGICA'", "ORDER BY c.chunk_index");
    ResultSet rs = mock(ResultSet.class);
    when(rs.getString("feature_number")).thenReturn("12.1", "12.1", "12.2");
    when(rs.getString("content")).thenReturn("a", "duplicada", "b");
    handler.getValue().processRow(rs);
    handler.getValue().processRow(rs);
    handler.getValue().processRow(rs);
    assertThat(result).containsExactly(Map.entry("12.1", "a"), Map.entry("12.2", "b"));
  }

  @Test
  @SuppressWarnings("unchecked")
  void activeSummaryPrefersTheOrganizationManualAndNeverSelectsThePdf() {
    var repo = new JdbcHelpManualRepository(jdbc);
    HelpManual manual = new HelpManual(UUID.randomUUID(), HelpScope.PLATFORM, null, HelpAudience.ADMIN, 3,
        HelpManualStatus.ACTIVE, "m.pdf", 1, 1, 1, new byte[0], null, UUID.randomUUID(), Instant.now(), Instant.now(), HelpSourceFormat.PDF, null);
    ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
    when(jdbc.query(sql.capture(), any(RowMapper.class), eq("ADMIN"), eq(org))).thenReturn(List.of(manual));

    assertThat(repo.findActiveSummary(HelpAudience.ADMIN, org)).contains(manual);

    assertThat(sql.getValue()).contains("''::bytea AS pdf_bytes", "status = 'ACTIVE'", "audience = ?",
        "organization_id = ? OR organization_id IS NULL", "ORDER BY (organization_id IS NULL) LIMIT 1")
        .doesNotContain("SELECT *");
  }

  @Test
  @SuppressWarnings("unchecked")
  void activeSummaryIsEmptyWhenThereIsNoActiveManual() {
    var repo = new JdbcHelpManualRepository(jdbc);
    when(jdbc.query(contains("status = 'ACTIVE'"), any(RowMapper.class), eq("STUDENT"), eq(org)))
        .thenReturn(List.of());

    assertThat(repo.findActiveSummary(HelpAudience.STUDENT, org)).isEmpty();
    verify(jdbc).query(contains("LIMIT 1"), any(RowMapper.class), eq("STUDENT"), eq(org));
  }
}
