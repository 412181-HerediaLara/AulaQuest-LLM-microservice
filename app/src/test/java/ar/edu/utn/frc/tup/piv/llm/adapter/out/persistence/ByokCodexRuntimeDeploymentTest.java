package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

/** Un modelo de Codex del catálogo no tiene credencial del sistema y el runtime igual lo encuentra. */
class ByokCodexRuntimeDeploymentTest {

  @Test
  @SuppressWarnings({"rawtypes", "unchecked"})
  void aCatalogueDeploymentWithoutASystemCredentialIsResolvedForTheTurn() throws Exception {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new ProviderCredentialRepository(jdbc, new ObjectMapper(), new OrganizationScopeContext());
    UUID id = UUID.randomUUID();
    List<String> statements = new ArrayList<>();
    ResultSet row = mock(ResultSet.class);
    when(row.getObject("id", UUID.class)).thenReturn(id);
    when(row.getObject("credential_id", UUID.class)).thenReturn(null);
    when(row.getString("provider_key")).thenReturn("chatgpt-codex");
    when(row.getString("model_id")).thenReturn("gpt-5.6-luna");
    when(row.getString("evaluator_state")).thenReturn("DISABLED");
    when(row.getTimestamp("created_at")).thenReturn(Timestamp.from(Instant.now()));
    when(row.getString("capabilities")).thenReturn("{}");
    when(jdbc.query(anyString(), any(RowMapper.class), eq(id))).thenAnswer(invocation -> {
      statements.add(invocation.getArgument(0));
      RowMapper mapper = invocation.getArgument(1);
      return List.of(mapper.mapRow(row, 0));
    });

    var deployment = repository.runtimeDeployment(id);

    assertThat(deployment).isPresent();
    assertThat(deployment.get().credentialId()).isNull();
    assertThat(deployment.get().modelId()).isEqualTo("gpt-5.6-luna");
    assertThat(statements).singleElement().asString()
        .contains("left join llm.provider_credentials c").contains("where d.id=?");
  }
}
