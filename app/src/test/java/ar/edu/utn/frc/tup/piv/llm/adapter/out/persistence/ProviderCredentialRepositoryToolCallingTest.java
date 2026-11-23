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
  void sealsOnlyWhileTheConfigurationStillHasTheProbedFingerprint() {
    UUID id = UUID.randomUUID();
    when(jdbc.update(contains("tool_calls_verified_config=?"), eq("fp"), eq(id), eq("fp"))).thenReturn(1);
    when(jdbc.update(contains("tool_calls_verified_config=?"), eq("old"), eq(id), eq("old"))).thenReturn(0);

    assertThat(repository.markVerified(id, "fp")).isTrue();
    // The credential was saved with another configuration while the probe ran:
    // the conditional update matches no row.
    assertThat(repository.markVerified(id, "old")).isFalse();
    assertThat(repository.markVerified(id, null)).isFalse();
    verify(jdbc).update(contains("sha256"), eq("fp"), eq(id), eq("fp"));
  }

  @Test
  void fingerprintsTheCurrentConfigurationOrNullWhenGone() {
    UUID id = UUID.randomUUID();
    when(jdbc.queryForList(contains("sha256"), eq(String.class), eq(id))).thenReturn(List.of("fp"));

    assertThat(repository.fingerprint(id)).isEqualTo("fp");
    assertThat(repository.fingerprint(UUID.randomUUID())).isNull();
  }
}
