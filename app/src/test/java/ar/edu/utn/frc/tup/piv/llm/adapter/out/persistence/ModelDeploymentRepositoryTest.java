package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.stubbing.Answer;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class ModelDeploymentRepositoryTest {

  @Test
  void listsEnabledDeployments() {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new ModelDeploymentRepository(jdbc, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
    UUID id = UUID.randomUUID();
    when(jdbc.query(contains("where d.state = 'ENABLED'"), any(RowMapper.class),
        eq(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID)))
        .thenAnswer(
            rows(
                r -> {
                  when(r.getObject("id", UUID.class)).thenReturn(id);
                  when(r.getString("provider_key")).thenReturn("openai");
                  when(r.getString("model_id")).thenReturn("gpt-4o-mini");
                  when(r.getString("model_version")).thenReturn("2024-07-18");
                  when(r.getString("state")).thenReturn("ENABLED");
                }));

    var items = repository.listEnabledDeployments();

    assertThat(items).hasSize(1);
    assertThat(items.get(0).id()).isEqualTo(id);
    assertThat(items.get(0).provider()).isEqualTo("openai");
    assertThat(items.get(0).state()).isEqualTo("ENABLED");
  }

  @Test
  void theKeyOfAModelIsReadOnceBecauseItNeverChanges() {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new ModelDeploymentRepository(jdbc, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
    UUID deployment = UUID.randomUUID();
    UUID key = UUID.randomUUID();
    when(jdbc.queryForList(contains("credential_id"), eq(UUID.class), eq(deployment))).thenReturn(List.of(key));

    assertThat(repository.credentialOf(deployment)).contains(key);
    assertThat(repository.credentialOf(deployment)).contains(key);
    assertThat(repository.credentialOf(null)).isEmpty();

    org.mockito.Mockito.verify(jdbc, org.mockito.Mockito.times(1))
        .queryForList(anyString(), eq(UUID.class), eq(deployment));
  }

  @Test
  void anUnknownModelHasNoKeyAndIsAskedAgainLater() {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new ModelDeploymentRepository(jdbc, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
    UUID deployment = UUID.randomUUID();
    when(jdbc.queryForList(anyString(), eq(UUID.class), eq(deployment))).thenReturn(List.of());

    assertThat(repository.credentialOf(deployment)).isEmpty();
    assertThat(repository.credentialOf(deployment)).isEmpty();

    org.mockito.Mockito.verify(jdbc, org.mockito.Mockito.times(2))
        .queryForList(anyString(), eq(UUID.class), eq(deployment));
  }

  @Test
  void aFailedKeyLookupNeverBreaksTheCall() {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new ModelDeploymentRepository(jdbc, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
    when(jdbc.queryForList(anyString(), eq(UUID.class), any())).thenThrow(new RuntimeException("base caída"));

    assertThat(repository.credentialOf(UUID.randomUUID())).isEmpty();
  }

  @Test
  void fallsBackToEmptyWhenNoRowsAreReturned() {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new ModelDeploymentRepository(jdbc, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
    when(jdbc.query(anyString(), any(RowMapper.class))).thenReturn(List.of());

    assertThat(repository.listEnabledDeployments()).isEmpty();
  }

  @Test
  void fallsBackToEmptyWhenTheTableIsUnavailable() {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new ModelDeploymentRepository(jdbc, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
    when(jdbc.query(anyString(), any(RowMapper.class)))
        .thenThrow(new RuntimeException("not ready"));

    assertThat(repository.listEnabledDeployments()).isEmpty();
  }

  @FunctionalInterface
  private interface ResultSetConfigurer {
    void configure(ResultSet rs) throws SQLException;
  }

  @Test
  void theRequestLimitIsReadOnlyWhenConfigured() {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new ModelDeploymentRepository(jdbc, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
    UUID limited = UUID.randomUUID();
    UUID open = UUID.randomUUID();
    when(jdbc.query(contains("max_request_tokens"), any(RowMapper.class), eq(limited)))
        .thenAnswer(rows(r -> when(r.getObject("max_request_tokens", Integer.class)).thenReturn(7000)));
    when(jdbc.query(contains("max_request_tokens"), any(RowMapper.class), eq(open)))
        .thenAnswer(rows(r -> when(r.getObject("max_request_tokens", Integer.class)).thenReturn(null)));

    assertThat(repository.maxRequestTokens(limited)).hasValue(7000);
    assertThat(repository.maxRequestTokens(open)).isEmpty();
    assertThat(repository.maxRequestTokens(UUID.randomUUID())).isEmpty();
  }

  private static Answer<List<?>> rows(ResultSetConfigurer config) {
    return invocation -> {
      RowMapper<?> mapper = invocation.getArgument(1);
      ResultSet rs = mock(ResultSet.class);
      config.configure(rs);
      List<Object> result = new ArrayList<>();
      result.add(mapper.mapRow(rs, 0));
      return result;
    };
  }
}
