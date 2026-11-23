package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class ProviderCredentialRepositoryToolCallingTest {
  private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
  private final ProviderCredentialRepository repository =
      new ProviderCredentialRepository(jdbc, new ObjectMapper(), new OrganizationScopeContext());

  @Test
  void reportsOnlyTheDeploymentsWithoutAToolCallVerification() {
    UUID verified = UUID.randomUUID();
    UUID pending = UUID.randomUUID();
    UUID missing = UUID.randomUUID();
    when(jdbc.queryForObject(contains("tool_calls_verified_config"), eq(Boolean.class), eq(verified)))
        .thenReturn(true);
    when(jdbc.queryForObject(contains("tool_calls_verified_config"), eq(Boolean.class), eq(pending)))
        .thenReturn(false);
    when(jdbc.queryForObject(contains("tool_calls_verified_config"), eq(Boolean.class), eq(missing)))
        .thenReturn(null);

    assertThat(repository.unverified(List.of(verified, pending, missing))).containsExactlyInAnyOrder(pending, missing);
    assertThat(repository.unverified(List.of(verified))).isEmpty();
  }

  @Test
  void marksTheDeploymentVerifiedNow() {
    UUID id = UUID.randomUUID();

    repository.markVerified(id);

    verify(jdbc).update(contains("tool_calls_verified_at=now(), tool_calls_verified_config"), eq(id));
  }
}
