package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialAdminPort.PreviousRequestLimit;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;

/** Reading of the statement that replaces a deployment's request limit: a
 * previous NULL is a state of its own, different from a missing row. The
 * statement itself runs against a real database in {@code ProviderRequestLimitIT}. */
class ProviderCredentialAdminRepositoryRequestLimitTest {

  private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
  private final ProviderCredentialAdminRepository repository =
      new ProviderCredentialAdminRepository(
          jdbc, new ObjectMapper(), new ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext());
  private final UUID deployment = UUID.randomUUID();

  @SuppressWarnings("unchecked")
  private void statementAnswers(ResultSet rs) {
    when(jdbc.query(contains("returning p.max_request_tokens"), any(ResultSetExtractor.class),
        eq(deployment), eq(6500)))
        .thenAnswer(call -> ((ResultSetExtractor<?>) call.getArgument(1)).extractData(rs));
  }

  @Test
  void aDeploymentWithoutALimitReturnsAPreviousLimitWhoseValueIsNull() throws Exception {
    ResultSet rs = mock(ResultSet.class);
    when(rs.next()).thenReturn(true);
    when(rs.getObject(1, Integer.class)).thenReturn(null);
    statementAnswers(rs);

    assertThat(repository.replaceMaxRequestTokens(deployment, 6500)).contains(new PreviousRequestLimit(null));
  }

  @Test
  void aDeploymentWithALimitReturnsIt() throws Exception {
    ResultSet rs = mock(ResultSet.class);
    when(rs.next()).thenReturn(true);
    when(rs.getObject(1, Integer.class)).thenReturn(8000);
    statementAnswers(rs);

    assertThat(repository.replaceMaxRequestTokens(deployment, 6500)).contains(new PreviousRequestLimit(8000));
  }

  @Test
  void aMissingDeploymentReturnsNoRow() throws Exception {
    ResultSet rs = mock(ResultSet.class);
    when(rs.next()).thenReturn(false);
    statementAnswers(rs);

    assertThat(repository.replaceMaxRequestTokens(deployment, 6500)).isEmpty();
  }
}
