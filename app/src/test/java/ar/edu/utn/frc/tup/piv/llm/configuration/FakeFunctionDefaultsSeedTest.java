package ar.edu.utn.frc.tup.piv.llm.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.EncryptedSecretService;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.stubbing.Answer;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class FakeFunctionDefaultsSeedTest {
  private static final UUID ORGANIZATION = UUID.fromString("a0000000-0000-4000-8000-000000000001");


  @Test
  void doesNothingWhenEveryFunctionAlreadyHasAnAssignment() {
    var jdbc = mock(JdbcTemplate.class);
    var configs = mock(FunctionModelConfigRepository.class);
    var crypto = mock(EncryptedSecretService.class);
    when(configs.find(ModelFunction.TUTOR))
        .thenReturn(Optional.of(new FunctionModelConfigRepository.Config(UUID.randomUUID(), true)));
    when(configs.find(ModelFunction.EVALUATOR))
        .thenReturn(Optional.of(new FunctionModelConfigRepository.Config(UUID.randomUUID(), true)));
    when(configs.find(ModelFunction.AGENT))
        .thenReturn(Optional.of(new FunctionModelConfigRepository.Config(UUID.randomUUID(), true)));
    var seed = new FakeFunctionDefaultsSeed(jdbc, configs, crypto, new OrganizationScopeContext(), ORGANIZATION);

    seed.run(null);

    verify(jdbc, never()).query(anyString(), any(RowMapper.class), any(Object[].class));
    verify(jdbc, never()).update(anyString(), any(Object[].class));
    verify(configs, never()).upsert(any(), any(), any());
  }

  @Test
  void createsCredentialDeploymentAndAssignsEveryFunctionWhenNothingExists() {
    var jdbc = mock(JdbcTemplate.class);
    var configs = mock(FunctionModelConfigRepository.class);
    var crypto = mock(EncryptedSecretService.class);
    when(configs.find(any())).thenReturn(Optional.empty());
    when(crypto.encrypt("{}"))
        .thenReturn(new EncryptedSecretService.EncryptedSecret(new byte[] {1}, new byte[] {2}));
    when(jdbc.query(contains("provider_credentials"), any(RowMapper.class), anyString(), eq(ORGANIZATION)))
        .thenReturn(List.of());
    when(jdbc.query(
            contains("model_deployments"), any(RowMapper.class), any(UUID.class), anyString()))
        .thenReturn(List.of());
    var seed = new FakeFunctionDefaultsSeed(jdbc, configs, crypto, new OrganizationScopeContext(), ORGANIZATION);

    seed.run(null);

    // El stub reporta "no existe" en las tres búsquedas de credencial (una por función), así que
    // cada una crea la suya; la reutilización entre llamadas la cubre el tercer test de esta clase.
    // El agente se siembra con el mismo modelo fake del tutor (desde V276 no lo hereda).
    verify(jdbc, times(3))
        .update(
            contains("insert into llm.provider_credentials"),
            any(UUID.class),
            eq("fake"),
            anyString(),
            eq("{}"),
            any(byte[].class),
            any(byte[].class),
            anyString(),
            any(UUID.class),
            eq(ORGANIZATION));
    verify(jdbc, times(2))
        .update(
            contains("insert into llm.model_deployments"),
            any(UUID.class),
            any(UUID.class),
            eq("fake"),
            eq("1"),
            eq("fake-socratic-v1"),
            eq("1"),
            eq("{}"));
    verify(jdbc, times(1))
        .update(
            contains("insert into llm.model_deployments"),
            any(UUID.class),
            any(UUID.class),
            eq("fake"),
            eq("1"),
            eq("fake-evaluator-v1"),
            eq("1"),
            eq("{}"));
    ArgumentCaptor<UUID> deploymentIds = ArgumentCaptor.forClass(UUID.class);
    ArgumentCaptor<ModelFunction> functions = ArgumentCaptor.forClass(ModelFunction.class);
    ArgumentCaptor<CallerIdentity> actors = ArgumentCaptor.forClass(CallerIdentity.class);
    verify(configs, times(3))
        .upsert(functions.capture(), deploymentIds.capture(), actors.capture());
    assertThat(functions.getAllValues())
        .containsExactly(ModelFunction.TUTOR, ModelFunction.EVALUATOR, ModelFunction.AGENT);
    assertThat(deploymentIds.getAllValues()).doesNotContainNull();
    assertThat(actors.getAllValues())
        .allSatisfy(
            actor -> {
              assertThat(actor.serviceId()).isEqualTo("llm-service");
              assertThat(actor.requestId()).isEqualTo("fake-defaults-seed");
            });
  }

  @Test
  void reusesAnExistingFakeCredentialAndDeploymentInsteadOfInsertingAgain() {
    var jdbc = mock(JdbcTemplate.class);
    var configs = mock(FunctionModelConfigRepository.class);
    var crypto = mock(EncryptedSecretService.class);
    UUID credentialId = UUID.randomUUID();
    UUID deploymentId = UUID.randomUUID();
    when(configs.find(ModelFunction.TUTOR)).thenReturn(Optional.empty());
    when(configs.find(ModelFunction.EVALUATOR))
        .thenReturn(Optional.of(new FunctionModelConfigRepository.Config(UUID.randomUUID(), true)));
    when(jdbc.query(contains("provider_credentials"), any(RowMapper.class), anyString(), eq(ORGANIZATION)))
        .thenAnswer(rows(r -> when(r.getObject(1, UUID.class)).thenReturn(credentialId)));
    when(jdbc.query(
            contains("model_deployments"), any(RowMapper.class), eq(credentialId), anyString()))
        .thenAnswer(rows(r -> when(r.getObject(1, UUID.class)).thenReturn(deploymentId)));
    var seed = new FakeFunctionDefaultsSeed(jdbc, configs, crypto, new OrganizationScopeContext(), ORGANIZATION);

    seed.run(null);

    verify(jdbc, never()).update(anyString(), any(Object[].class));
    verify(configs, times(1)).upsert(eq(ModelFunction.TUTOR), eq(deploymentId), any());
  }

  @FunctionalInterface
  private interface ResultSetConfigurer {
    void configure(ResultSet rs) throws SQLException;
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
