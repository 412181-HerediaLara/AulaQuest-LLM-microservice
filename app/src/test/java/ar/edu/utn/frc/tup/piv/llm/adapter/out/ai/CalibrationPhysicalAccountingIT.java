package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AiModelPriceRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.JdbcEconomicLedgerAdapter;
import ar.edu.utn.frc.tup.piv.llm.application.exception.SecretStoreUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationCredential;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.EconomicTelemetry;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.GatewayPhysicalAccounting;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

class CalibrationPhysicalAccountingIT {
  private static final PostgreSQLContainer<?> DATABASE = new PostgreSQLContainer<>(
      DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));
  private JdbcTemplate jdbc;
  private AiProviderAdapter provider;
  private ProviderSecretStorePort secrets;
  private CalibrationProviderAdapter calibration;
  private UUID request;
  private UUID course;
  private UUID key;
  private UUID deployment;
  private final List<Long> waits = new ArrayList<>();

  @BeforeAll
  static void migrate() {
    DATABASE.start();
    Flyway.configure()
        .placeholders(java.util.Map.of("existing_data_organization_id", "a0000000-0000-4000-8000-000000000001")).dataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword())
        .schemas("llm").defaultSchema("llm").createSchemas(true).load().migrate();
  }

  @AfterAll
  static void stop() {
    DATABASE.stop();
  }

  @BeforeEach
  void setup() {
    var source = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
    jdbc = new JdbcTemplate(source);
    var ledger = new JdbcEconomicLedgerAdapter(jdbc, new DataSourceTransactionManager(source));
    var physical = new GatewayPhysicalAccounting(ledger, new AiModelPriceRepository(jdbc),
        new EconomicTelemetry(new SimpleMeterRegistry()), true);
    provider = mock(AiProviderAdapter.class);
    secrets = mock(ProviderSecretStorePort.class);
    when(secrets.resolve(any())).thenReturn(Map.of());
    var registry = mock(ProviderRegistry.class);
    when(registry.required("synthetic")).thenReturn(provider);
    var credentials = mock(ProviderCredentialPort.class);
    key = UUID.randomUUID();
    deployment = UUID.randomUUID();
    course = UUID.randomUUID();
    request = UUID.randomUUID();
    when(credentials.get(key)).thenReturn(Optional.of(new ProviderCredentialPort.Credential(
        new ProviderCredentialPort.CredentialIdentity(key, "synthetic", "test"),
        new ProviderCredentialPort.CredentialSecrets(null, null, "mask", "synthetic/ref", 1),
        new ProviderCredentialPort.CredentialStatus(Map.of(), "ACTIVE", Instant.now(), null, null, UUID.randomUUID()))));
    calibration = new CalibrationProviderAdapter(new ProviderInvocationGateway(registry, secrets), registry, credentials,
        new CalibrationProviderAdapter.Retries(3, Duration.ZERO), waits::add, physical);
    MDC.put(TraceContext.REQUEST_ID_MDC_KEY, request.toString());
    MDC.put(TraceContext.TRACEPARENT_MDC_KEY, TraceContext.newRoot());
  }

  @AfterEach
  void restore() {
    MDC.clear();
  }

  @Test
  void each429HasItsOwnPhysicalRecordWithoutAnotherQuotaOrLogicalCharge() {
    var limited = new ProviderException("PROVIDER_HTTP_429", "synthetic", null, ProviderFailure.http(429));
    when(provider.invoke(any(), any())).thenThrow(limited, limited).thenReturn(new ProviderReply("{}", 4, 3, "fp"));
    assertEquals(4, invoke().inputTokens());
    assertEquals(List.of(0L, 0L), waits);
    var rows = jdbc.queryForList("select * from llm.ai_call_log where request_id = ? order by attempt_sequence", request.toString());
    assertEquals(3, rows.size());
    assertEquals(List.of("FAILED", "FAILED", "UNKNOWN"), rows.stream().map(row -> row.get("outcome")).toList());
    assertEquals(1, rows.stream().map(row -> row.get("gateway_operation_id")).distinct().count());
    assertEquals(List.of(1, 2, 3), rows.stream().map(row -> row.get("attempt_sequence")).toList());
    for (var row : rows) {
      assertEquals(key, row.get("credential_id"));
      assertEquals("USER", row.get("credential_scope").toString());
      assertEquals(deployment, row.get("deployment_id"));
      assertEquals(course, row.get("course_cohort_id"));
      assertNull(row.get("user_id"));
      assertNull(row.get("economic_operation_id"));
      assertNull(row.get("cost_usd"));
      assertEquals("OBSERVED", row.get("attempt_state"));
    }
    verify(provider, times(3)).invoke(any(), any());
    assertEquals(0, jdbc.queryForObject("select count(*) from llm.gateway_economic_operations", Integer.class));
  }

  @Test
  void vaultFailureBeforeDispatchCreatesNoPhysicalOrLogicalConsumption() {
    when(secrets.resolve(any())).thenThrow(new SecretStoreUnavailableException(new IllegalStateException("synthetic")));
    assertThrows(ProviderException.class, this::invoke);
    assertEquals(0, jdbc.queryForObject("select count(*) from llm.ai_call_log where request_id = ?", Integer.class, request.toString()));
    verify(provider, never()).invoke(any(), any());
    // Adapted: SECRET_STORE_UNAVAILABLE is TRANSPORT_FAILURE, which is transient, so the
    // calibration now retries it with waits (2 s, 4 s, 8 s in production; 3 waits here).
    // The retries still create no physical or logical record and never reach the provider.
    assertEquals(3, waits.size());
  }

  private ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationProviderReply invoke() {
    var credential = new CalibrationCredential(new CalibrationCredential.Identity(key, "synthetic", "test"),
        new CalibrationCredential.Secrets(null, null, "mask"), new CalibrationCredential.Status(Map.of(), "ACTIVE", Instant.now()));
    return AiCallScope.with(new AiCallAttribution(AiCallDomain.PLATFORM, course, null), () -> calibration.invoke(
        deployment, credential, new CalibrationProviderInvocation(request.toString(), "synthetic", null, Duration.ofSeconds(5))));
  }
}
