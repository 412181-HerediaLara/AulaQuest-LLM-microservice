package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class ProviderCredentialAdminRepositoryRequestLimitTest {
  @Test
  void replacingTheLimitReturnsThePreviousValueOrNullWhenThereWasNoneOrNoRow() throws Exception {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new ProviderCredentialAdminRepository(jdbc, new ObjectMapper());
    UUID deployment = UUID.randomUUID();
    ResultSet rs = mock(ResultSet.class);
    when(rs.getObject(1, Integer.class)).thenReturn(8000);
    when(jdbc.query(contains("returning p.max_request_tokens"), any(RowMapper.class), eq(deployment), eq(6500)))
        .thenAnswer(call -> List.of(((RowMapper<?>) call.getArgument(1)).mapRow(rs, 0)));

    assertThat(repository.replaceMaxRequestTokens(deployment, 6500)).isEqualTo(8000);
    assertThat(repository.replaceMaxRequestTokens(UUID.randomUUID(), 6500)).isNull();
  }
}
