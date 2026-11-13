package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.help;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpFeatureRoutePort;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class JdbcHelpFeatureRouteRepositoryTest {

  private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
  private final JdbcHelpFeatureRouteRepository repo = new JdbcHelpFeatureRouteRepository(jdbc);

  @Test
  @SuppressWarnings("unchecked")
  void findByTitleKeyIsScopedByAudienceAndKey() {
    when(jdbc.query(contains("title_key = ?"), any(RowMapper.class), eq("ADMIN"), eq("alertas")))
        .thenReturn(List.of("/admin/alerts"));

    assertThat(repo.findByTitleKey(HelpAudience.ADMIN, "alertas")).contains("/admin/alerts");
    when(jdbc.query(contains("title_key = ?"), any(RowMapper.class), eq("ADMIN"), eq("otra")))
        .thenReturn(List.of());
    assertThat(repo.findByTitleKey(HelpAudience.ADMIN, "otra")).isEmpty();
  }

  @Test
  @SuppressWarnings("unchecked")
  void findAllMapsTheRows() throws SQLException {
    ArgumentCaptor<RowMapper<HelpFeatureRoutePort.Stored>> mapper = ArgumentCaptor.forClass(RowMapper.class);
    repo.findAll(HelpAudience.ADMIN);
    verify(jdbc).query(contains("WHERE audience = ?"), mapper.capture(), eq("ADMIN"));
    ResultSet rs = mock(ResultSet.class);
    when(rs.getString("title_key")).thenReturn("k");
    when(rs.getString("feature_title")).thenReturn("K");
    when(rs.getString("feature_number")).thenReturn("1.1");
    when(rs.getString("route")).thenReturn("/r");

    assertThat(mapper.getValue().mapRow(rs, 0)).isEqualTo(new HelpFeatureRoutePort.Stored("k", "K", "1.1", "/r"));
  }

  @Test
  void upsertUsesOnConflictPerEntryAndDeleteIsByKey() {
    UUID user = UUID.randomUUID();
    repo.upsertAll(HelpAudience.ADMIN, List.of(new HelpFeatureRoutePort.Stored("k", "K", "1.1", "/r")), user);
    verify(jdbc).update(contains("ON CONFLICT (audience, title_key) DO UPDATE"),
        eq("ADMIN"), eq("k"), eq("K"), eq("1.1"), eq("/r"), eq(user));

    when(jdbc.update(contains("DELETE"), eq("ADMIN"), eq("k"))).thenReturn(1);
    assertThat(repo.delete(HelpAudience.ADMIN, "k")).isEqualTo(1);
  }

  @Test
  void insertIfAbsentNeverOverwritesAStoredRoute() {
    UUID user = UUID.randomUUID();
    repo.insertIfAbsent(HelpAudience.ADMIN, List.of(new HelpFeatureRoutePort.Stored("k", "K", "1.1", "/r")), user);
    verify(jdbc).update(contains("ON CONFLICT (audience, title_key) DO NOTHING"),
        eq("ADMIN"), eq("k"), eq("K"), eq("1.1"), eq("/r"), eq(user));
  }
}
