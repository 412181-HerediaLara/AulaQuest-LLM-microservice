package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.EncryptedSecretService.EncryptedSecret;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.Usage;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.VaultSecret;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext.OrganizationScopeUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCapabilities;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.stubbing.Answer;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class ProviderCredentialRepositoryTest {

  @FunctionalInterface
  private interface ResultSetConfigurer {
    void configure(ResultSet rs) throws SQLException;
  }

  private static ResultSet rs(ResultSetConfigurer config) throws SQLException {
    ResultSet rs = mock(ResultSet.class);
    config.configure(rs);
    return rs;
  }

  @SafeVarargs
  @SuppressWarnings({"rawtypes", "unchecked"})
  private static Answer<List<?>> rowsOf(ResultSetConfigurer... configs) {
    return invocation -> {
      RowMapper mapper = invocation.getArgument(1);
      List<Object> result = new ArrayList<>();
      for (int index = 0; index < configs.length; index++)
        result.add(mapper.mapRow(rs(configs[index]), index));
      return result;
    };
  }

  private static final ProviderCapabilities CAPS =
      new ProviderCapabilities(true, true, true, false, false, false, false, false, false);

  private static void stubCredentialQuery(JdbcTemplate jdbc, ResultSetConfigurer config) {
    when(jdbc.query(contains("encrypted_secrets"), any(RowMapper.class), any(UUID.class)))
        .thenAnswer(rowsOf(config));
  }

  private static void stubDeploymentQuery(JdbcTemplate jdbc, ResultSetConfigurer config) {
    when(jdbc.query(
            contains("from llm.model_deployments d"), any(RowMapper.class), any(UUID.class)))
        .thenAnswer(rowsOf(config));
  }

  @Test
  void theEvaluatorInUseIsADefaultOnlyWhenItIsACalibrationCandidateOfTheRequestOrganization() {
    var jdbc = mock(JdbcTemplate.class);
    var scope = new OrganizationScopeContext();
    var repository = new ProviderCredentialRepository(jdbc, new ObjectMapper(), scope);
    var inUse = new ProviderCredentialRepository.Deployment(
        new ProviderCredentialRepository.DeploymentIdentity(
            UUID.randomUUID(), UUID.randomUUID(), "fake", "fake", "fake-evaluator"),
        new ProviderCredentialRepository.DeploymentStatus(
            "ACTIVE", Instant.now(), 1, Instant.now(), java.util.Map.of()));
    try (var binding = scope.bindOrganization(UUID.randomUUID())) {
      when(jdbc.query(contains("evaluator_state='ACTIVE'"), any(RowMapper.class), any(UUID.class)))
          .thenReturn(java.util.List.of(inUse));
      assertThat(repository.activeCandidate()).contains(inUse);

      // The seeded function_model_config without a candidate slot of this organization does not count.
      when(jdbc.query(contains("evaluator_state='ACTIVE'"), any(RowMapper.class), any(UUID.class)))
          .thenReturn(java.util.List.of());
      when(jdbc.query(contains("function_model_config"), any(RowMapper.class), any(UUID.class)))
          .thenReturn(java.util.List.of());
      assertThat(repository.activeCandidate()).isEmpty();
    }
  }

  @Test
  void withoutAnOrganizationInContextThereIsNoEvaluatorInUse() {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new ProviderCredentialRepository(jdbc, new ObjectMapper(), new OrganizationScopeContext());

    assertThat(repository.activeCandidate()).isEmpty();
  }

  @Test
  void aWorkerResolvesTheEvaluatorInUseInTheOrganizationOfTheCourse() {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new ProviderCredentialRepository(jdbc, new ObjectMapper(), new OrganizationScopeContext());
    var course = UUID.randomUUID();
    var organization = UUID.randomUUID();
    var inUse = new ProviderCredentialRepository.Deployment(
        new ProviderCredentialRepository.DeploymentIdentity(
            UUID.randomUUID(), UUID.randomUUID(), "fake", "fake", "fake-evaluator"),
        new ProviderCredentialRepository.DeploymentStatus(
            "ACTIVE", Instant.now(), 1, Instant.now(), java.util.Map.of()));
    when(jdbc.queryForList(contains("course_organizations"), eq(UUID.class), eq(course)))
        .thenReturn(java.util.List.of(organization));
    when(jdbc.query(contains("evaluator_state='ACTIVE'"), any(RowMapper.class), eq(organization)))
        .thenReturn(java.util.List.of(inUse));

    assertThat(repository.activeCandidate(course)).contains(inUse);
  }

  @Test
  void createPersistsAndLoadsBackTheCredential() {
    var jdbc = mock(JdbcTemplate.class);
    var scope = new OrganizationScopeContext();
    var repository = new ProviderCredentialRepository(jdbc, new ObjectMapper(), scope);
    UUID actor = UUID.randomUUID();
    EncryptedSecret encrypted = new EncryptedSecret("enc".getBytes(), new byte[] {9});
    stubCredentialQuery(
        jdbc,
        r -> {
          when(r.getObject("id", UUID.class)).thenReturn(UUID.randomUUID());
          when(r.getString("provider_key")).thenReturn("openai");
          when(r.getString("display_name")).thenReturn("API OpenAI");
          when(r.getString("public_configuration")).thenReturn("{\"baseUrl\":\"x\"}");
          when(r.getBytes("encrypted_secrets")).thenReturn("enc".getBytes());
          when(r.getBytes("secret_nonce")).thenReturn(new byte[] {9});
          when(r.getString("secret_mask")).thenReturn("•••• total");
          when(r.getString("state")).thenReturn("ACTIVE");
          when(r.getTimestamp("created_at")).thenReturn(Timestamp.from(Instant.now()));
        });

    ProviderCredentialPort.Credential saved;
    try (var ignored = scope.bindOrganization(UUID.randomUUID())) {
      saved = repository.create(
          new ProviderCredentialRepository.NewCredential("openai", "API OpenAI", Map.of("baseUrl", "x"), encrypted, "•••• total"), actor);
    }

    assertThat(saved.providerKey()).isEqualTo("openai");
    assertThat(saved.state()).isEqualTo("ACTIVE");
    verify(jdbc)
        .update(
            contains("secret_source,secret_ref,secret_version"),
            any(),
            any(),
            any(),
            any(),
            any(),
            any(),
            any(),
            any(),
            eq("GLOBAL"),
            any(),
            eq("LOCAL"),
            any(),
            any(),
            org.mockito.ArgumentMatchers.isNull(),
            any(UUID.class));
  }

  @Test
  void createStampsTheOrganizationOfTheRequest() {
    var jdbc = mock(JdbcTemplate.class);
    var scope = new OrganizationScopeContext();
    var repository = new ProviderCredentialRepository(jdbc, new ObjectMapper(), scope);
    UUID organization = UUID.randomUUID();
    when(jdbc.query(contains("encrypted_secrets"), any(RowMapper.class), any(UUID.class))).thenReturn(List.of());

    try (var ignored = scope.bindOrganization(organization)) {
      assertThatThrownBy(() -> repository.create(new ProviderCredentialRepository.NewCredential(
          "openai", "x", Map.of(), new EncryptedSecret(new byte[0], new byte[0]), "m"), UUID.randomUUID()))
          .isInstanceOf(NoSuchElementException.class);
    }

    verify(jdbc).update(contains("owner_user_id,organization_id"), any(), any(), any(), any(), any(), any(),
        any(), any(), eq("GLOBAL"), any(), eq("LOCAL"), any(), any(), any(), eq(organization));
  }

  @Test
  void listWithoutOrganizationFailsClosed() {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new ProviderCredentialRepository(jdbc, new ObjectMapper());

    assertThatThrownBy(repository::list).isInstanceOf(OrganizationScopeUnavailableException.class);
  }

  @Test
  void aGlobalKeyWithoutOrganizationIsNeverWritten() {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new ProviderCredentialRepository(jdbc, new ObjectMapper());

    assertThatThrownBy(() -> repository.create(new ProviderCredentialRepository.NewCredential(
        "openai", "x", Map.of(), new EncryptedSecret(new byte[0], new byte[0]), "m"), UUID.randomUUID()))
        .isInstanceOf(OrganizationScopeUnavailableException.class);

    verifyNoInteractions(jdbc);
  }

  @Test
  void aCourseKeyWithoutOrganizationIsStillWritten() {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new ProviderCredentialRepository(jdbc, new ObjectMapper());
    when(jdbc.query(contains("encrypted_secrets"), any(RowMapper.class), any(UUID.class))).thenReturn(List.of());
    var secret = new VaultSecret("test/not-accessed", 1);
    var course = new ProviderCredentialPort.StoredCredential(
        new ProviderCredentialPort.CredentialIdentity(UUID.randomUUID(), "openai", "del curso"),
        UUID.randomUUID(), Map.of(), secret, "m");

    assertThatThrownBy(() -> repository.create(course, UUID.randomUUID())).isInstanceOf(NoSuchElementException.class);

    verify(jdbc).update(contains("owner_user_id,organization_id"), any(), any(), any(), any(), any(), any(),
        any(), any(), eq("COURSE"), any(), eq("VAULT"), any(), any(), any(), org.mockito.ArgumentMatchers.isNull());
  }

  @Test
  void aPersonalKeyIsStampedWithTheOrganizationOfTheRequest() {
    var jdbc = mock(JdbcTemplate.class);
    var scope = new OrganizationScopeContext();
    var repository = new ProviderCredentialRepository(jdbc, new ObjectMapper(), scope);
    when(jdbc.query(contains("encrypted_secrets"), any(RowMapper.class), any(UUID.class))).thenReturn(List.of());
    UUID organization = UUID.randomUUID();

    try (var ignored = scope.bindOrganization(organization)) {
      assertThatThrownBy(() -> repository.create(personalKey(), UUID.randomUUID()))
          .isInstanceOf(NoSuchElementException.class);
    }

    verify(jdbc).update(contains("owner_user_id,organization_id"), any(), any(), any(), any(), any(), any(),
        any(), any(), eq("USER"), any(), eq("VAULT"), any(), any(), any(), eq(organization));
  }

  @Test
  void aPersonalKeyWithoutOrganizationIsNeverWritten() {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new ProviderCredentialRepository(jdbc, new ObjectMapper());

    assertThatThrownBy(() -> repository.create(personalKey(), UUID.randomUUID()))
        .isInstanceOf(OrganizationScopeUnavailableException.class);

    verifyNoInteractions(jdbc);
  }

  private static ProviderCredentialPort.StoredCredential personalKey() {
    return new ProviderCredentialPort.StoredCredential(
        new ProviderCredentialPort.CredentialIdentity(UUID.randomUUID(), "openai", "mia"),
        null, Map.of(), new VaultSecret("test/not-accessed", 1), "m", UUID.randomUUID());
  }

  @Test
  void inRequestOrganizationComparesTheKeyOrItsCourseOwnerWithTheRequest() {
    var jdbc = mock(JdbcTemplate.class);
    var scope = new OrganizationScopeContext();
    var repository = new ProviderCredentialRepository(jdbc, new ObjectMapper(), scope);
    UUID own = UUID.randomUUID();
    UUID foreign = UUID.randomUUID();
    UUID organization = UUID.randomUUID();
    when(jdbc.queryForObject(contains("c.organization_id=?)"), eq(Boolean.class),
        eq(own), eq(organization))).thenReturn(true);
    when(jdbc.queryForObject(contains("c.organization_id=?)"), eq(Boolean.class),
        eq(foreign), eq(organization))).thenReturn(false);

    try (var ignored = scope.bindOrganization(organization)) {
      assertThat(repository.inRequestOrganization(own)).isTrue();
      assertThat(repository.inRequestOrganization(foreign)).isFalse();
    }
    assertThatThrownBy(() -> repository.inRequestOrganization(own))
        .isInstanceOf(OrganizationScopeUnavailableException.class);
  }

  @Test
  void createThrowsWhenTheInsertedRowCannotBeLoaded() {
    var jdbc = mock(JdbcTemplate.class);
    var scope = new OrganizationScopeContext();
    var repository = new ProviderCredentialRepository(jdbc, new ObjectMapper(), scope);
    when(jdbc.query(contains("encrypted_secrets"), any(RowMapper.class), any(UUID.class)))
        .thenReturn(List.of());

    try (var ignored = scope.bindOrganization(UUID.randomUUID())) {
      assertThatThrownBy(
              () ->
                  repository.create(
              new ProviderCredentialRepository.NewCredential("openai", "x", Map.of(), new EncryptedSecret(new byte[0], new byte[0]), "m"), UUID.randomUUID()))
          .isInstanceOf(NoSuchElementException.class);
    }
  }

  @Test
  void listBuildsCredentialSummaries() {
    var jdbc = mock(JdbcTemplate.class);
    var scope = new OrganizationScopeContext();
    var repository = new ProviderCredentialRepository(jdbc, new ObjectMapper(), scope);
    UUID id = UUID.randomUUID();
    UUID organization = UUID.randomUUID();
    when(jdbc.query(contains("organization_id=?"), any(RowMapper.class), eq(organization)))
        .thenAnswer(
            rowsOf(
                r -> {
                  when(r.getObject("id", UUID.class)).thenReturn(id);
                  when(r.getString("provider_key")).thenReturn("openai");
                  when(r.getString("display_name")).thenReturn("API");
                  when(r.getString("public_configuration")).thenReturn("{\"baseUrl\":\"x\"}");
                  when(r.getString("secret_mask")).thenReturn("••••");
                  when(r.getString("state")).thenReturn("ACTIVE");
                  when(r.getTimestamp("created_at")).thenReturn(Timestamp.from(Instant.now()));
                }));

    List<ProviderCredentialRepository.CredentialSummary> items;
    try (var ignored = scope.bindOrganization(organization)) {
      items = repository.list();
    }

    assertThat(items).hasSize(1);
    assertThat(items.get(0).id()).isEqualTo(id);
    assertThat(items.get(0).configuration()).containsEntry("baseUrl", "x");
  }

  @Test
  void getRejectsInvalidPublicConfigurationJson() {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new ProviderCredentialRepository(jdbc, new ObjectMapper());
    when(jdbc.query(contains("encrypted_secrets"), any(RowMapper.class), any(UUID.class)))
        .thenAnswer(
            rowsOf(
                r -> {
                  when(r.getString("public_configuration")).thenReturn("not-json");
                }));

    assertThatThrownBy(() -> repository.get(UUID.randomUUID()))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("Configuración de proveedor inválida");
  }

  @Test
  void disableRequiresAnActiveCredential() {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new ProviderCredentialRepository(jdbc, new ObjectMapper(),
        ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
    UUID id = UUID.randomUUID();
    when(jdbc.update(contains("state='DISABLED'"), any(UUID.class), any(UUID.class))).thenReturn(1);
    repository.disable(id);
    verify(jdbc).update(contains("state='DISABLED'"), eq(id), eq(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID));

    when(jdbc.update(contains("state='DISABLED'"), any(UUID.class), any(UUID.class))).thenReturn(0);
    assertThatThrownBy(() -> repository.disable(id))
        .isInstanceOfSatisfying(CodedException.class, e -> assertThat(e.code() + ":" + LlmErrorCode.statusOf(e).value()).isEqualTo("LLM_CREDENTIAL_NOT_ACTIVE:409"))
        .hasMessageContaining("no está activa");
  }

  @Test
  void createCandidateRejectsSlotsOutsideOneToThree() {
    var repository = new ProviderCredentialRepository(mock(JdbcTemplate.class), new ObjectMapper());

    assertThatThrownBy(() -> repository.createCandidate(UUID.randomUUID(), model(), 0))
        .isInstanceOfSatisfying(CodedException.class, e -> assertThat(e.code() + ":" + LlmErrorCode.statusOf(e).value()).isEqualTo("VALIDATION_ERROR:422"));
    assertThatThrownBy(() -> repository.createCandidate(UUID.randomUUID(), model(), 4))
        .isInstanceOfSatisfying(CodedException.class, e -> assertThat(e.code() + ":" + LlmErrorCode.statusOf(e).value()).isEqualTo("VALIDATION_ERROR:422"));
  }

  @Test
  void createCandidateRequiresAnActiveCredential() {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new ProviderCredentialRepository(jdbc, new ObjectMapper());
    UUID credentialId = UUID.randomUUID();
    stubCredentialQuery(
        jdbc,
        r -> {
          when(r.getString("public_configuration")).thenReturn("{}");
          when(r.getString("state")).thenReturn("DISABLED");
          when(r.getTimestamp("created_at")).thenReturn(Timestamp.from(Instant.now()));
        });

    assertThatThrownBy(() -> repository.createCandidate(credentialId, model(), 1))
        .isInstanceOfSatisfying(CodedException.class, e -> assertThat(e.code() + ":" + LlmErrorCode.statusOf(e).value()).isEqualTo("LLM_CREDENTIAL_NOT_ACTIVE:409"))
        .hasMessageContaining("no está activa");
  }

  @Test
  void aTeachersPersonalKeyCannotBeAnEvaluatorCandidate() {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new ProviderCredentialRepository(jdbc, new ObjectMapper());
    UUID credentialId = UUID.randomUUID();
    stubCredentialQuery(
        jdbc,
        r -> {
          when(r.getString("public_configuration")).thenReturn("{}");
          when(r.getString("state")).thenReturn("ACTIVE");
          when(r.getObject("owner_user_id", UUID.class)).thenReturn(UUID.randomUUID());
          when(r.getTimestamp("created_at")).thenReturn(Timestamp.from(Instant.now()));
        });

    assertThatThrownBy(() -> repository.createCandidate(credentialId, model(), 1))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo("LLM_DEPLOYMENT_FOREIGN_SCOPE"))
        .hasMessageContaining("key personal");
    verify(jdbc, never()).update(contains("insert into llm.model_deployments"), any(), any(), any(), any(), any(),
        any(), any(), any());
  }

  @Test
  void calibrationNeverVerifiesAPersonalKeyDeployment() {
    var jdbc = mock(JdbcTemplate.class);
    UUID id = UUID.randomUUID();
    when(jdbc.queryForObject(contains("owner_user_id is not null"), eq(Boolean.class), eq(id))).thenReturn(true);
    var repository = new ProviderCredentialRepository(jdbc, new ObjectMapper());

    assertThat(repository.isPersonalKeyDeployment(id)).isTrue();
    assertThatThrownBy(() -> repository.markVerifiedByCalibration(id))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo("LLM_DEPLOYMENT_FOREIGN_SCOPE"));
    verify(jdbc, never()).update(contains("chat_verified_at"), eq(id));
    assertThat(repository.isPersonalKeyDeployment(UUID.randomUUID())).isFalse();
  }

  @Test
  void createCandidatePersistsAndLoadsTheDeployment() {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new ProviderCredentialRepository(jdbc, new ObjectMapper());
    UUID credentialId = UUID.randomUUID();
    UUID deploymentId = UUID.randomUUID();
    stubCredentialQuery(
        jdbc,
        r -> {
          when(r.getObject("id", UUID.class)).thenReturn(credentialId);
          when(r.getString("provider_key")).thenReturn("openai");
          when(r.getString("public_configuration")).thenReturn("{}");
          when(r.getString("state")).thenReturn("ACTIVE");
          when(r.getTimestamp("created_at")).thenReturn(Timestamp.from(Instant.now()));
        });
    stubDeploymentQuery(
        jdbc,
        r -> {
          when(r.getObject("id", UUID.class)).thenReturn(deploymentId);
          when(r.getObject("credential_id", UUID.class)).thenReturn(credentialId);
          when(r.getString("provider_key")).thenReturn("openai");
          when(r.getString("display_name")).thenReturn("API");
          when(r.getString("model_id")).thenReturn("gpt-4o-mini");
          when(r.getString("evaluator_state")).thenReturn("CANDIDATE");
          when(r.getTimestamp("created_at")).thenReturn(Timestamp.from(Instant.now()));
          when(r.getObject("candidate_slot", Integer.class)).thenReturn(1);
          when(r.getTimestamp("chat_verified_at")).thenReturn(null);
          when(r.getString("capabilities")).thenReturn("{}");
        });

    var deployment = repository.createCandidate(credentialId, model(), 1);

    assertThat(deployment.modelId()).isEqualTo("gpt-4o-mini");
    assertThat(deployment.candidateSlot()).isEqualTo(1);
    verify(jdbc)
        .update(
            contains("insert into llm.model_deployments"),
            any(),
            any(),
            any(),
            any(),
            any(),
            any(),
            any(),
            any());
  }

  @Test
  void deploymentQueriesBuildDeploymentRows() {
    var jdbc = mock(JdbcTemplate.class);
    var scope = new OrganizationScopeContext();
    var repository = new ProviderCredentialRepository(jdbc, new ObjectMapper(), scope);
    UUID id = UUID.randomUUID();
    UUID organization = UUID.randomUUID();
    ResultSetConfigurer config =
        r -> {
          when(r.getObject("id", UUID.class)).thenReturn(id);
          when(r.getObject("credential_id", UUID.class)).thenReturn(UUID.randomUUID());
          when(r.getString("provider_key")).thenReturn("openai");
          when(r.getString("display_name")).thenReturn("API");
          when(r.getString("model_id")).thenReturn("gpt-4o-mini");
          when(r.getString("evaluator_state")).thenReturn("ACTIVE");
          when(r.getTimestamp("created_at")).thenReturn(Timestamp.from(Instant.now()));
          when(r.getObject("candidate_slot", Integer.class)).thenReturn(2);
          when(r.getTimestamp("chat_verified_at")).thenReturn(null);
          when(r.getString("capabilities")).thenReturn("{}");
        };
    when(jdbc.query(contains("and c.organization_id=? order by d.candidate_slot"), any(RowMapper.class),
        eq(organization))).thenAnswer(rowsOf(config));
    when(jdbc.query(contains("d.evaluator_state='ACTIVE'"), any(RowMapper.class), eq(organization)))
        .thenAnswer(rowsOf(config));
    when(jdbc.query(contains("d.calibration_target=true"), any(RowMapper.class), eq(organization)))
        .thenAnswer(rowsOf(config));

    try (var ignored = scope.bindOrganization(organization)) {
      assertThat(repository.deployments()).hasSize(1);
      assertThat(repository.active()).isPresent();
      assertThat(repository.calibrationTarget()).isPresent();
    }
    assertThatThrownBy(repository::deployments).isInstanceOf(OrganizationScopeUnavailableException.class);

    stubDeploymentQuery(jdbc, config);
    assertThat(repository.deployment(id)).isPresent();
    assertThat(repository.forId(id)).isPresent();
  }

  @Test
  void selectForCalibrationUpdatesAndFailsWhenCandidateCannotBeSelected() {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new ProviderCredentialRepository(jdbc, new ObjectMapper());
    UUID id = UUID.randomUUID();
    when(jdbc.query(contains("select organization_id from llm.model_deployments where id=?"), any(RowMapper.class),
        eq(id))).thenAnswer(invocation -> java.util.List.of(Optional.empty()));
    when(jdbc.update(contains("calibration_target=true where id=?"), any(UUID.class)))
        .thenReturn(1);
    repository.selectForCalibration(id);

    when(jdbc.update(contains("calibration_target=true where id=?"), any(UUID.class)))
        .thenReturn(0);
    assertThatThrownBy(() -> repository.selectForCalibration(id))
        .isInstanceOfSatisfying(CodedException.class, e -> assertThat(e.code() + ":" + LlmErrorCode.statusOf(e).value()).isEqualTo("LLM_CANDIDATE_NOT_FOUND:409"))
        .hasMessageContaining("no existe o está deshabilitado");
  }

  @Test
  void activateRequiresAChatVerifiedCandidate() {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new ProviderCredentialRepository(jdbc, new ObjectMapper());
    UUID id = UUID.randomUUID();
    when(jdbc.query(contains("select organization_id from llm.model_deployments where id=?"), any(RowMapper.class),
        eq(id))).thenAnswer(invocation -> java.util.List.of(Optional.empty()));
    when(jdbc.update(
            contains("evaluator_state='ACTIVE',calibration_target=true where id=?"),
            any(UUID.class)))
        .thenReturn(1);
    repository.activate(id);

    when(jdbc.update(
            contains("evaluator_state='ACTIVE',calibration_target=true where id=?"),
            any(UUID.class)))
        .thenReturn(0);
    assertThatThrownBy(() -> repository.activate(id))
        .isInstanceOfSatisfying(CodedException.class, e -> assertThat(e.code() + ":" + LlmErrorCode.statusOf(e).value()).isEqualTo("LLM_CANDIDATE_NOT_ACTIVATABLE:409"))
        .hasMessageContaining("responder correctamente");
  }

  // A model that does not exist answers not found and nothing is released or replaced.
  @Test
  void activatingOrSelectingAMissingModelChangesNothing() {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new ProviderCredentialRepository(jdbc, new ObjectMapper());
    UUID id = UUID.randomUUID();

    assertThatThrownBy(() -> repository.activate(id)).isInstanceOf(CodedException.class);
    assertThatThrownBy(() -> repository.selectForCalibration(id)).isInstanceOf(CodedException.class);

    verify(jdbc, never()).update(contains("update llm.model_deployments"), any(UUID.class));
    verify(jdbc, never()).update(contains("update llm.model_deployments"));
  }

  // What activate and select stop using is limited to the organization of the model that comes in,
  // under a lock keyed by that organization.
  @Test
  void activatingOrSelectingOnlyReleasesModelsOfTheSameOrganization() {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new ProviderCredentialRepository(jdbc, new ObjectMapper());
    UUID id = UUID.randomUUID();
    UUID organization = UUID.randomUUID();
    when(jdbc.query(contains("select organization_id from llm.model_deployments where id=?"), any(RowMapper.class),
        eq(id))).thenAnswer(invocation -> java.util.List.of(Optional.of(organization)));
    when(jdbc.update(contains("set evaluator_state='ACTIVE',calibration_target=true where id=?"), any(UUID.class)))
        .thenReturn(1);
    when(jdbc.update(contains("calibration_target=true where id=?"), any(UUID.class))).thenReturn(1);

    repository.activate(id);
    repository.selectForCalibration(id);

    verify(jdbc).update(org.mockito.AdditionalMatchers.and(contains("(evaluator_state='ACTIVE' or calibration_target)"),
        contains("organization_id is not distinct from")), eq(id));
    verify(jdbc).update(org.mockito.AdditionalMatchers.and(contains("set calibration_target=false where calibration_target"),
        contains("organization_id is not distinct from")), eq(id));
    verify(jdbc, org.mockito.Mockito.times(2)).query(contains("pg_advisory_xact_lock"),
        any(org.springframework.jdbc.core.RowCallbackHandler.class), eq("llm:evaluator-slots:" + organization));
  }

  @Test
  void calibrationVerificationSqlUsesCoalesceToKeepAnEarlierDate() {
    var jdbc = mock(JdbcTemplate.class);
    UUID id = UUID.randomUUID();

    new ProviderCredentialRepository(jdbc, new ObjectMapper()).markVerifiedByCalibration(id);

    verify(jdbc).update(contains("chat_verified_at=coalesce(chat_verified_at,now())"), eq(id));
  }

  @Test
  void markChatVerifiedAndRecordUsagePersist() {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new ProviderCredentialRepository(jdbc, new ObjectMapper());
    UUID id = UUID.randomUUID();

    repository.markChatVerified(id);
    repository.recordUsage(id, "ADMIN_TEST", 3, 4);

    verify(jdbc).update(contains("chat_verified_at=now()"), eq(id));
    verify(jdbc)
        .update(
            contains("insert into llm.llm_usage_records"), eq(id), eq("ADMIN_TEST"), eq(3), eq(4));
  }

  @Test
  void archiveCandidateFailsWhenTheCandidateDoesNotExist() {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new ProviderCredentialRepository(jdbc, new ObjectMapper());
    UUID id = UUID.randomUUID();
    when(jdbc.update(contains("candidate_archived_at=now(),candidate_slot=null"), any(UUID.class)))
        .thenReturn(1);
    repository.archiveCandidate(id);

    when(jdbc.update(contains("candidate_archived_at=now(),candidate_slot=null"), any(UUID.class)))
        .thenReturn(0);
    assertThatThrownBy(() -> repository.archiveCandidate(id))
        .isInstanceOfSatisfying(CodedException.class, e -> assertThat(e.code() + ":" + LlmErrorCode.statusOf(e).value()).isEqualTo("LLM_CANDIDATE_NOT_FOUND:409"))
        .hasMessageContaining("no existe");
  }

  @Test
  void usageAggregatesAndFallsBackToZerosWhenEmpty() {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new ProviderCredentialRepository(jdbc, new ObjectMapper());
    UUID id = UUID.randomUUID();
    when(jdbc.query(
            contains("coalesce(sum(input_tokens),0)"), any(RowMapper.class), any(UUID.class)))
        .thenAnswer(
            rowsOf(
                r -> {
                  when(r.getLong("input_tokens")).thenReturn(11L);
                  when(r.getLong("output_tokens")).thenReturn(22L);
                  when(r.getLong("admin_test_count")).thenReturn(33L);
                  when(r.getLong("evaluation_count")).thenReturn(44L);
                }));

    assertThat(repository.usage(id)).isEqualTo(new Usage(11, 22, 33, 44));

    when(jdbc.query(
            contains("coalesce(sum(input_tokens),0)"), any(RowMapper.class), any(UUID.class)))
        .thenReturn(List.of());
    assertThat(repository.usage(id)).isEqualTo(new Usage(0, 0, 0, 0));
  }

  @Test
  void codedFailuresCarryTheirParamsAndFieldErrors() {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new ProviderCredentialRepository(jdbc, new ObjectMapper(),
        ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
    UUID id = UUID.randomUUID();
    when(jdbc.update(contains("state='DISABLED'"), any(UUID.class), any(UUID.class))).thenReturn(0);
    when(jdbc.update(contains("evaluator_state='ACTIVE',calibration_target=true"), any(UUID.class)))
        .thenReturn(0);

    assertThatThrownBy(() -> repository.disable(id))
        .isInstanceOfSatisfying(
            CodedException.class, e -> assertThat(e.params()).containsEntry("credentialId", id));
    assertThatThrownBy(() -> repository.activate(id))
        .isInstanceOfSatisfying(
            CodedException.class, e -> assertThat(e.params()).containsEntry("deploymentId", id));
    assertThatThrownBy(() -> repository.createCandidate(id, model(), 4))
        .isInstanceOfSatisfying(
            CodedException.class,
            e ->
                assertThat(e.errors())
                    .containsExactly(
                        Map.of(
                            "field", "slot",
                            "code", "VALIDATION_OUT_OF_RANGE",
                            "params", Map.of("min", 1, "max", 3))));
  }

  @Test
  void createRejectsUnserializableConfiguration() throws Exception {
    var jdbc = mock(JdbcTemplate.class);
    ObjectMapper failing = mock(ObjectMapper.class);
    when(failing.writeValueAsString(any())).thenThrow(new JsonProcessingException("boom") {});
    var repository = new ProviderCredentialRepository(jdbc, failing);

    assertThatThrownBy(
            () ->
                repository.create(
            new ProviderCredentialRepository.NewCredential("openai", "x", Map.of("k", "v"), new EncryptedSecret(new byte[0], new byte[0]), "m"), UUID.randomUUID()))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("No se pudo serializar");
  }

  @Test
  void createCandidateRejectsUnserializableCapabilities() throws Exception {
    var jdbc = mock(JdbcTemplate.class);
    ObjectMapper failing = mock(ObjectMapper.class);
    when(failing.writeValueAsString(any())).thenThrow(new JsonProcessingException("boom") {});
    var repository = new ProviderCredentialRepository(jdbc, failing);
    UUID credentialId = UUID.randomUUID();
    stubCredentialQuery(
        jdbc,
        r -> {
          when(r.getString("public_configuration")).thenReturn("{}");
          when(r.getString("state")).thenReturn("ACTIVE");
          when(r.getTimestamp("created_at")).thenReturn(Timestamp.from(Instant.now()));
        });

    assertThatThrownBy(() -> repository.createCandidate(credentialId, model(), 1))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("No se pudo serializar");
  }

  private static ModelDescriptor model() {
    return new ModelDescriptor("gpt-4o-mini", "GPT-4o Mini", "rev-1", CAPS, Map.of());
  }
}
