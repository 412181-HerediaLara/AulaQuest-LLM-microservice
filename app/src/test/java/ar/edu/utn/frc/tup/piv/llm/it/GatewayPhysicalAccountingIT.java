package ar.edu.utn.frc.tup.piv.llm.it;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.ProviderInvocationGateway;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.ProviderRegistry;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AiModelPriceRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AiConsumptionRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.JdbcEconomicLedgerAdapter;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiCallLogPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PhysicalAttemptPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.*;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.*;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.*;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.*;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** Gateway real + PostgreSQL real; solo la red y el almacén de secretos son fakes. */
class GatewayPhysicalAccountingIT {
  private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(
      DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));
  private JdbcTemplate jdbc;
  private JdbcEconomicLedgerAdapter ledger;
  private AiProviderAdapter provider;
  private ProviderSecretStorePort secrets;
  private ProviderInvocationGateway boundary;
  private GatewayExecutor executor;
  private GatewayUsageLog usage;
  private AiCallLogPort legacy;
  private UUID request;
  private UUID course;
  private UUID deployment;
  private ProviderCredentialPort.Credential credential;

  @BeforeAll
  static void migrate() {
    POSTGRES.start();
    Flyway.configure()
        .placeholders(java.util.Map.of("existing_data_organization_id", "a0000000-0000-4000-8000-000000000001")).dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
        .schemas("llm").defaultSchema("llm").createSchemas(true).load().migrate();
  }

  @AfterAll
  static void stop() {
    POSTGRES.stop();
  }

  @BeforeEach
  void fixture() {
    var source = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    jdbc = new JdbcTemplate(source);
    ledger = new JdbcEconomicLedgerAdapter(jdbc, new DataSourceTransactionManager(source));
    provider = mock(AiProviderAdapter.class);
    secrets = mock(ProviderSecretStorePort.class);
    var registry = mock(ProviderRegistry.class);
    when(registry.required("openai")).thenReturn(provider);
    when(secrets.resolve(any())).thenReturn(Map.of("apiKey", "synthetic-secret-never-persist"));
    boundary = new ProviderInvocationGateway(registry, secrets);
    request = UUID.randomUUID();
    course = UUID.randomUUID();
    deployment = UUID.randomUUID();
    credential = credential(null);
    MDC.put(TraceContext.REQUEST_ID_MDC_KEY, request.toString());
    MDC.put(TraceContext.TRACEPARENT_MDC_KEY, "00-12345678901234567890123456789012-1234567890123456-01");
    when(provider.invoke(any(), any())).thenReturn(new ProviderReply("respuesta", 7, 3, "fp"));
    legacy = mock(AiCallLogPort.class);
    configure(ledger, true);
  }

  @AfterEach
  void restoreTrace() {
    MDC.clear();
  }

  private void configure(PhysicalAttemptPort physical, boolean enabled) {
    configure(physical, enabled, CourseAiMode.AI_ENABLED);
  }

  private void configure(PhysicalAttemptPort physical, boolean enabled, CourseAiMode mode) {
    var properties = new GatewayProperties();
    var calculator = new AiCallCostCalculator(properties, null, null);
    usage = new GatewayUsageLog(null, calculator, AiCallLogWriter.synchronous(legacy), null, ignored -> mode, enabled);
    var observer = new GatewayPhysicalAccounting(physical, new AiModelPriceRepository(jdbc),
        new EconomicTelemetry(new SimpleMeterRegistry()), enabled, ignored -> mode);
    executor = new GatewayExecutor(properties, new GatewayBudget(), usage, observer);
  }

  @Test
  void unknownCourseModeIsNotInventedWhenObservationIsOff() {
    configure(ledger, false, CourseAiMode.UNKNOWN);
    AiCallScope.with(new AiCallAttribution(AiCallDomain.TUTOR, course, null),
        () -> run(Duration.ofSeconds(5), result -> { }));
    assertEquals(0, count());
    verify(legacy).save(any());
  }

  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.EnumSource(CourseAiMode.class)
  void physicalCourseModeSnapshotKeepsUnknownAsSqlNullAndReportsDoNotTreatItAsDisabled(CourseAiMode mode) {
    configure(ledger, true, mode);
    UUID organization = UUID.randomUUID();
    jdbc.update("insert into llm.course_organizations(course_id,organization_id) values (?,?)", course, organization);
    AiCallScope.with(new AiCallAttribution(AiCallDomain.TUTOR, course, null),
        () -> run(Duration.ofSeconds(5), result -> { }));
    Boolean expected = switch (mode) {
      case AI_ENABLED -> Boolean.TRUE;
      case NO_AI -> Boolean.FALSE;
      case UNKNOWN -> null;
    };
    assertEquals(expected, row().get("course_ai_enabled"));
    assertEquals(mode == CourseAiMode.UNKNOWN,
        jdbc.queryForObject("select course_ai_enabled is null from llm.ai_call_log where request_id = ?",
            Boolean.class, request.toString()));
    var today = LocalDate.now(ZoneOffset.UTC);
    var organizations = new OrganizationScopeContext();
    try (var ignored = organizations.bindOrganization(organization)) {
      var reports = new AiConsumptionRepository(jdbc, organizations);
      for (boolean includeNonAi : new boolean[] {false, true}) {
        var filter = new ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter(today, today, includeNonAi);
        long calls = reports.byModel(filter, AiCallDomain.TUTOR).stream()
            .filter(model -> request.toString().equals(model.model())).mapToLong(model -> model.totals().calls()).sum();
        assertEquals(includeNonAi || mode != CourseAiMode.NO_AI ? 1 : 0, calls);
      }
    }
    assertEquals(1, count());
    verifyNoInteractions(legacy);
  }

  @Test
  void oneCanonicalRowUsesActualCourseCredentialReportedTokensAndSnapshot() {
    credential = credential(course);
    jdbc.update("insert into llm.ai_model_price(provider,model,usd_per_1k_input,usd_per_1k_output,effective_from)"
        + " values ('openai',?,1,2,?)", request.toString(), java.sql.Timestamp.from(Instant.EPOCH));
    var attribution = new AiCallAttribution(AiCallDomain.TUTOR, course, UUID.randomUUID());
    AtomicReference<AiCallAttribution> workerScope = new AtomicReference<>();
    when(provider.invoke(any(), any())).thenAnswer(invocation -> {
      workerScope.set(AiCallScope.current());
      assertEquals(request.toString(), MDC.get(TraceContext.REQUEST_ID_MDC_KEY));
      return new ProviderReply("respuesta", 7, 3, "fp");
    });

    AiCallScope.with(attribution, () -> run(Duration.ofSeconds(5), result -> { }));

    var row = row();
    assertEquals(1, count());
    assertEquals(attribution, workerScope.get());
    assertEquals(course, row.get("course_cohort_id"));
    assertEquals(Boolean.TRUE, row.get("course_ai_enabled"));
    assertEquals(credential.id(), row.get("credential_id"));
    assertEquals("COURSE", row.get("credential_scope").toString());
    assertEquals(deployment, row.get("deployment_id"));
    assertEquals(7, row.get("input_tokens"));
    assertEquals(3, row.get("output_tokens"));
    assertEquals("REPORTED", row.get("usage_quality"));
    assertEquals("CALCULATED", row.get("cost_quality"));
    assertEquals(new BigDecimal("0.01300000"), row.get("cost_usd"));
    assertTrue(row.get("price_source").toString().startsWith("ai_model_price:"));
    assertNull(row.get("economic_operation_id"));
    verifyNoInteractions(legacy);
    assertEquals(1, usage.recent(10).size());
    assertEquals(AiCallAttribution.NONE, AiCallScope.current());
  }

  @Test
  void globalCredentialUnknownPriceAndKnownZeroUsageArePreserved() {
    when(provider.invoke(any(), any())).thenReturn(new ProviderReply("ok", 0, 0, null));
    run(Duration.ofSeconds(5), result -> { });
    var row = row();
    assertEquals("GLOBAL", row.get("credential_scope").toString());
    assertEquals(0, row.get("input_tokens"));
    assertEquals("REPORTED", row.get("usage_quality"));
    assertNull(row.get("cost_usd"));
    assertEquals("UNKNOWN", row.get("cost_quality"));
    var restored = new ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AiCallLogRepository(jdbc)
        .successfulUsageSince(Instant.now().minusSeconds(30));
    assertTrue(restored.stream().filter(value -> value.function() == ModelFunction.EVALUATOR)
        .anyMatch(value -> value.calls() > 0));
  }

  @Test
  void aTeacherKeyIsRecordedAsUserNotAsGlobal() {
    // "Mis keys" (#205): la key del docente no tiene curso, pero no es de la plataforma.
    credential = new ProviderCredentialPort.Credential(
        new ProviderCredentialPort.CredentialIdentity(UUID.randomUUID(), "openai", "synthetic"),
        new ProviderCredentialPort.CredentialSecrets(new byte[] {1}, new byte[] {2}, "mask"),
        new ProviderCredentialPort.CredentialStatus(Map.of(), "ACTIVE", Instant.now(), null, null, UUID.randomUUID()));

    run(Duration.ofSeconds(5), result -> { });

    assertEquals(credential.id(), row().get("credential_id"));
    assertEquals("USER", row().get("credential_scope").toString());
  }

  @Test
  void reusedUserKeyAndRotationKeepIdentityWithoutMixingCoursesOrKeys() {
    UUID teacher = UUID.randomUUID();
    var identity = new ProviderCredentialPort.CredentialIdentity(UUID.randomUUID(), "openai", "synthetic");
    credential = new ProviderCredentialPort.Credential(identity,
        new ProviderCredentialPort.CredentialSecrets(new byte[] {1}, new byte[] {2}, "mask"),
        new ProviderCredentialPort.CredentialStatus(Map.of(), "ACTIVE", Instant.now(), null, null, teacher));
    UUID otherCourse = UUID.randomUUID();
    AiCallScope.with(new AiCallAttribution(AiCallDomain.EVALUATOR, course, teacher),
        () -> run(Duration.ofSeconds(5), result -> { }));
    credential = new ProviderCredentialPort.Credential(identity,
        new ProviderCredentialPort.CredentialSecrets(new byte[] {3}, new byte[] {4}, "rotated"),
        new ProviderCredentialPort.CredentialStatus(Map.of(), "ACTIVE", Instant.now(), null, Instant.now(), teacher));
    AiCallScope.with(new AiCallAttribution(AiCallDomain.EVALUATOR, otherCourse, teacher),
        () -> run(Duration.ofSeconds(5), result -> { }));
    var second = credential(null);
    credential = second;
    run(Duration.ofSeconds(5), result -> { });
    assertEquals(3, count());
    assertEquals(2, jdbc.queryForObject("select count(distinct course_cohort_id) from llm.ai_call_log"
        + " where request_id = ? and credential_id = ? and credential_scope::text = 'USER'",
        Integer.class, request.toString(), identity.id()));
    assertEquals(1, jdbc.queryForObject("select count(*) from llm.ai_call_log where request_id = ?"
        + " and credential_id = ? and credential_scope::text = 'GLOBAL'", Integer.class, request.toString(), second.id()));
    assertEquals(0, jdbc.queryForObject("select count(*) from llm.ai_call_log where request_id = ?"
        + " and economic_operation_id is not null", Integer.class, request.toString()));
    verify(provider, times(3)).invoke(any(), any());
    verifyNoInteractions(legacy);
  }

  @Test
  void absentUsageIsEstimatedAndPartialReportedUsageStaysPartial() {
    when(provider.invoke(any(), any())).thenReturn(
        new ProviderReply("respuesta", 0, 0, null, new ProviderReply.ReportedUsage(null, null)));
    run(Duration.ofSeconds(5), result -> { });
    assertEquals("ESTIMATED", row().get("usage_quality"));
    assertEquals(2, row().get("input_tokens"));
    when(provider.invoke(any(), any())).thenReturn(
        new ProviderReply("respuesta", 7, 0, null, new ProviderReply.ReportedUsage(7, null)));
    run(Duration.ofSeconds(5), result -> { });
    assertEquals(2, count());
    var partial = jdbc.queryForMap("select * from llm.ai_call_log where request_id = ? and usage_quality = 'REPORTED'", request.toString());
    assertEquals(7, partial.get("input_tokens"));
    assertNull(partial.get("output_tokens"));
    assertNull(partial.get("cost_usd"));
  }

  @Test
  void secretResolutionOrValidationFailureDoesNotCreatePhysicalConsumption() {
    when(secrets.resolve(any())).thenThrow(new IllegalStateException("synthetic-secret-never-persist"));
    assertThrows(ProviderException.class, () -> run(Duration.ofSeconds(5), result -> { }));
    assertEquals(0, count());
    verify(provider, never()).invoke(any(), any());
    reset(secrets);
    when(secrets.resolve(any())).thenReturn(Map.of());
    doThrow(new ProviderException("INVALID_CONFIGURATION", "synthetic")).when(provider).validate(any());
    assertThrows(ProviderException.class, () -> run(Duration.ofSeconds(5), result -> { }));
    assertEquals(0, count());
    verifyNoInteractions(legacy);
  }

  @Test
  void invalidResponseKeepsPhysicalUsageAndCannotBecomeSuccessful() {
    assertThrows(IllegalArgumentException.class, () -> run(Duration.ofSeconds(5),
        result -> { throw new IllegalArgumentException("synthetic-invalid"); }));
    assertEquals("INVALID", row().get("outcome"));
    assertEquals(7, row().get("input_tokens"));
    assertEquals(1, count());
  }

  @Test
  void explicitCandidateSequenceSharesOperationAndNeverCreatesLogicalCharge() {
    when(provider.invoke(any(), any())).thenThrow(new ProviderException("PROVIDER_HTTP_503", "synthetic", null, ProviderFailure.http(503)))
        .thenThrow(new ProviderException("PROVIDER_HTTP_503", "synthetic", null, ProviderFailure.http(503)))
        .thenReturn(new ProviderReply("ok", 5, 2, null));
    GatewayPhysicalScope.operation(() -> {
      assertThrows(RuntimeException.class, () -> run(Duration.ofSeconds(5), result -> { }));
      assertThrows(RuntimeException.class, () -> run(Duration.ofSeconds(5), result -> { }));
      return run(Duration.ofSeconds(5), result -> { });
    });
    assertEquals(3, count());
    assertEquals(1, jdbc.queryForObject("select count(distinct gateway_operation_id) from llm.ai_call_log where request_id = ?",
        Integer.class, request.toString()));
    assertEquals(List.of(1, 2, 3), jdbc.queryForList("select attempt_sequence from llm.ai_call_log where request_id = ? order by attempt_sequence",
        Integer.class, request.toString()));
    assertEquals(0, jdbc.queryForObject("select count(*) from llm.ai_call_log where request_id = ? and economic_operation_id is not null",
        Integer.class, request.toString()));
    verifyNoInteractions(legacy);
  }

  @Test
  void timeoutKeepsSamePhysicalIdentityWhenProviderReturnsLate() throws Exception {
    var entered = new CountDownLatch(1);
    var release = new CountDownLatch(1);
    var returned = new CountDownLatch(1);
    when(provider.invoke(any(), any())).thenAnswer(invocation -> {
      entered.countDown();
      boolean done = false;
      while (!done) {
        try { done = release.await(5, TimeUnit.SECONDS); } catch (InterruptedException ignored) { /* fake ignores cancel */ }
      }
      returned.countDown();
      return new ProviderReply("late", 11, 4, null);
    });
    try {
      // El proveedor bloquea hasta release: el timeout vence igual. El margen cubre que prepare compara
      // el deadline de la JVM con clock_timestamp() de Postgres, que puede ir ~2 s adelantado (Docker en WSL2).
      assertThrows(RuntimeException.class, () -> run(Duration.ofSeconds(4), result -> { }));
      assertTrue(entered.await(5, TimeUnit.SECONDS));
      UUID id = (UUID) row().get("id");
      assertEquals("TIMEOUT", row().get("outcome"));
      release.countDown();
      assertTrue(returned.await(5, TimeUnit.SECONDS));
      org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
          assertEquals(11, row().get("input_tokens")));
      assertEquals(id, row().get("id"));
      assertEquals("TIMEOUT", row().get("outcome"));
      assertEquals(1, count());
    } finally {
      release.countDown();
    }
  }

  @Test
  void persistenceFailureBeforeDispatchPreventsProviderAndLegacyWrites() {
    var physical = mock(PhysicalAttemptPort.class);
    when(physical.prepare(any())).thenThrow(new EconomicFailure(EconomicFailure.Reason.PERSISTENCE_UNAVAILABLE));
    configure(physical, true);
    assertThrows(EconomicFailure.class, () -> run(Duration.ofSeconds(5), result -> { }));
    verify(provider, never()).invoke(any(), any());
    verifyNoInteractions(legacy);
    assertEquals(0, count());
  }

  @Test
  void lostPrepareAcknowledgementDoesNotDispatchOrCreateAnotherIdentity() {
    PhysicalAttemptPort physical = spy(ledger);
    doAnswer(invocation -> {
      ledger.prepare(invocation.getArgument(0));
      throw new EconomicFailure(EconomicFailure.Reason.PERSISTENCE_UNAVAILABLE);
    }).when(physical).prepare(any());
    configure(physical, true);
    assertThrows(EconomicFailure.class, () -> run(Duration.ofSeconds(5), result -> { }));
    verify(provider, never()).invoke(any(), any());
    assertEquals(1, count());
    assertEquals("AUTHORIZED", row().get("attempt_state"));
  }

  @Test
  void flagOffKeepsLegacyWriterAndDoesNotReadOrWriteEconomicPorts() {
    var physical = mock(PhysicalAttemptPort.class);
    configure(physical, false);
    run(Duration.ofSeconds(5), result -> { });
    verifyNoInteractions(physical);
    verify(legacy).save(any());
    assertEquals(0, count());
  }

  @Test
  void physicalCredentialAttributionIsImmutableAndReplayCannotChangeIt() {
    run(Duration.ofSeconds(5), result -> { });
    assertThrows(org.springframework.dao.DataAccessException.class,
        () -> jdbc.update("update llm.ai_call_log set credential_scope = 'COURSE' where request_id = ?", request.toString()));
    assertEquals("GLOBAL", row().get("credential_scope").toString());
    var stored = row();
    var operation = new PhysicalAttemptPort.Operation((UUID) stored.get("gateway_operation_id"),
        ModelFunction.EVALUATOR, AiCallAttribution.NONE,
        new ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.LogicalOperation.Trace(
            request.toString(), MDC.get(TraceContext.TRACEPARENT_MDC_KEY)));
    var changed = new ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort.Attempt(
        (UUID) stored.get("id"), 1,
        new ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort.Target("openai", request.toString(), deployment,
            new ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort.CredentialAttribution(UUID.randomUUID(), "GLOBAL")),
        null);
    var error = assertThrows(EconomicFailure.class, () -> ledger.prepare(new PhysicalAttemptPort.Request(
        operation, changed, ((java.sql.Timestamp) stored.get("dispatch_deadline")).toInstant())));
    assertEquals(EconomicFailure.Reason.IDEMPOTENCY_CONFLICT, error.reason());
    assertEquals(1, count());
  }


  @Test
  void theCallerOrganizationReachesTheWorkerAndTheRow() {
    UUID organization = UUID.randomUUID();
    var organizations = new OrganizationScopeContext();
    var observer = new GatewayPhysicalAccounting(ledger, new AiModelPriceRepository(jdbc),
        new EconomicTelemetry(new SimpleMeterRegistry()), true, ignored -> CourseAiMode.AI_ENABLED, null);
    org.springframework.test.util.ReflectionTestUtils.setField(observer, "organizations", organizations);
    executor = new GatewayExecutor(new GatewayProperties(), new GatewayBudget(), usage, observer);
    var seenByWorker = new AtomicReference<java.util.Optional<UUID>>();
    when(provider.invoke(any(), any())).thenAnswer(invocation -> {
      seenByWorker.set(organizations.organizationId());
      return new ProviderReply("respuesta", 7, 3, "fp");
    });

    try (var ignored = organizations.bindOrganization(organization)) {
      AiCallScope.with(new AiCallAttribution(AiCallDomain.PLATFORM, null, null),
          () -> run(Duration.ofSeconds(5), result -> { }));
    }

    assertEquals(java.util.Optional.of(organization), seenByWorker.get());
    assertEquals(organization, row().get("organization_id"));
  }

  @Test
  void theRoutingReasonOfThePolicyReachesTheRowOnTheEconomicPath() {
    // Auditoría 2026-11-19 (H01): con la observación económica el escritor legado
    // no escribe, y la fila quedaba sin motivo; fallback-usage contaba 0 respaldos.
    RoutingReasonScope.with(ar.edu.utn.frc.tup.piv.llm.domain.policy.RoutingReason.ORG_FALLBACK, () -> {
      run(Duration.ofSeconds(5), result -> { });
      return null;
    });

    assertEquals("ORG_FALLBACK", row().get("routing_reason"));
  }

  @Test
  void anExplicitAttributionReasonWinsOverTheScopeLikeTheLegacyWriter() {
    var attribution = new AiCallAttribution(AiCallDomain.PLATFORM, null, null, "STUDENT_FALLBACK");
    RoutingReasonScope.with(ar.edu.utn.frc.tup.piv.llm.domain.policy.RoutingReason.ORG, () -> {
      AiCallScope.with(attribution, () -> run(Duration.ofSeconds(5), result -> { }));
      return null;
    });

    assertEquals("STUDENT_FALLBACK", row().get("routing_reason"));
  }

  @Test
  void withoutAPolicyScopeTheRowKeepsNoReason() {
    run(Duration.ofSeconds(5), result -> { });

    assertNull(row().get("routing_reason"));
  }

  @Test
  void tutorTimedWorkerRetainsCourseAttributionAndStreamingIdentity() {
    credential = credential(course);
    when(provider.stream(any(), any(), any())).thenAnswer(invocation -> {
      assertEquals(course, AiCallScope.current().courseCohortId());
      Consumer<String> delta = invocation.getArgument(2);
      delta.accept("ok");
      return new ProviderReply("ok", 2, 1, null);
    });
    var attribution = new AiCallAttribution(AiCallDomain.TUTOR, course, UUID.randomUUID());
    Supplier<ProviderReply> call = () -> boundary.stream(deployment, credential,
        new ProviderInvocationGateway.StreamInvocation(request.toString(), "prompt",
            new InferenceSettings("v2", null, null, null, null, false, 32), Duration.ofSeconds(5)), delta -> { });
    var spec = new GatewayExecutor.Spec<>(new GatewayExecutor.Target(ModelFunction.TUTOR, "openai", request.toString()),
        new GatewayExecutor.Execution<>(2, Duration.ofSeconds(5),
            new GatewayExecutor.Callbacks<>(call, result -> new int[] {result.inputTokens(), result.outputTokens()}, result -> { }),
            remaining -> call.get()),
        new GatewayExecutor.FailurePolicy("timeout", "failure", ModelTimeoutException::new, false), attribution);
    var operation = executor.startTutorOperation(Duration.ofSeconds(5));
    executor.runTutor(spec, operation, observation -> { });
    assertEquals("TUTOR", row().get("function_key"));
    assertEquals(course, row().get("course_cohort_id"));
    assertEquals(deployment, row().get("deployment_id"));
    assertEquals("VALID", row().get("outcome"));
    assertEquals(1, count());
    verifyNoInteractions(legacy);
  }

  @Test
  void embeddingBatchRecordsOnePhysicalAttemptAndKeepsDeployment() {
    when(provider.embed(any(), any())).thenReturn(new ProviderEmbeddings(List.of(new float[4], new float[4]), 13));
    var call = (Supplier<ProviderEmbeddings>) () -> boundary.embed(deployment, credential,
        new ProviderEmbeddingRequest(request.toString(), List.of("one", "two"), EmbeddingInputType.DOCUMENT));
    executor.run(new GatewayExecutor.Spec<>(new GatewayExecutor.Target(ModelFunction.EMBEDDING, "openai", request.toString()),
        new GatewayExecutor.Execution<>(2, Duration.ofSeconds(5),
            new GatewayExecutor.Callbacks<>(call, result -> new int[] {result.inputTokens(), 0}, result -> { })),
        new GatewayExecutor.FailurePolicy("timeout", "failure", ModelTimeoutException::new, false)));
    assertEquals(1, count());
    assertEquals(13, row().get("input_tokens"));
    assertEquals(0, row().get("output_tokens"));
    assertEquals("REPORTED", row().get("usage_quality"));
    assertEquals(deployment, row().get("deployment_id"));
    verifyNoInteractions(legacy);
  }

  @Test
  void explicitLegacyRetryCreatesNewAttemptsWithoutLosingPriorFailure() {
    when(provider.invoke(any(), any())).thenThrow(
        new ProviderException("PROVIDER_HTTP_503", "synthetic", null, ProviderFailure.http(503)))
        .thenReturn(new ProviderReply("ok", 3, 2, null));
    Supplier<ProviderReply> call = () -> boundary.invoke(deployment, credential,
        new ProviderInvocation(request.toString(), "prompt",
            new InferenceSettings("v2", null, null, null, null, false, 32), Duration.ofSeconds(5)));
    executor.run(new GatewayExecutor.Spec<>(new GatewayExecutor.Target(ModelFunction.GENERATOR, "openai", request.toString()),
        new GatewayExecutor.Execution<>(2, Duration.ofSeconds(5), new GatewayExecutor.Callbacks<>(call, null, result -> { })),
        new GatewayExecutor.FailurePolicy("timeout", "failure", ModelTimeoutException::new, true)));
    assertEquals(2, count());
    assertEquals(List.of("FAILED", "VALID"), jdbc.queryForList(
        "select outcome from llm.ai_call_log where request_id = ? order by attempt_sequence", String.class, request.toString()));
    verify(provider, times(2)).invoke(any(), any());
    verifyNoInteractions(legacy);
  }

  @Test
  void failureSavingProviderEvidenceLeavesDurablePendingIntentWithoutRetry() {
    var physical = spy(ledger);
    doThrow(new EconomicFailure(EconomicFailure.Reason.PERSISTENCE_UNAVAILABLE)).when(physical).record(any(), any());
    configure(physical, true);
    assertThrows(EconomicFailure.class, () -> run(Duration.ofSeconds(5), result -> { }));
    assertEquals(1, count());
    assertEquals("AUTHORIZED", row().get("attempt_state"));
    assertNull(row().get("cost_usd"));
    verify(provider, times(1)).invoke(any(), any());
    verifyNoInteractions(legacy);
  }

  @Test
  void delayedSecretResolutionAfterTimeoutNeverDispatches() throws Exception {
    var release = new CountDownLatch(1);
    var returned = new CountDownLatch(1);
    when(secrets.resolve(any())).thenAnswer(invocation -> {
      boolean done = false;
      while (!done) {
        try { done = release.await(5, TimeUnit.SECONDS); } catch (InterruptedException ignored) { /* simulate slow dependency */ }
      }
      returned.countDown();
      return Map.of();
    });
    try {
      assertThrows(RuntimeException.class, () -> run(Duration.ofMillis(300), result -> { }));
      release.countDown();
      assertTrue(returned.await(5, TimeUnit.SECONDS));
      org.awaitility.Awaitility.await().during(Duration.ofMillis(150)).atMost(Duration.ofSeconds(3))
          .untilAsserted(() -> verify(provider, never()).invoke(any(), any()));
      assertEquals(0, count());
    } finally {
      release.countDown();
    }
  }


  @Test
  void realTutorSelectorAndRuntimeAdapterAttributeThreeCandidatesWithoutDuplicateWrites() {
    var service = tutorChain();
    var attribution = new AiCallAttribution(AiCallDomain.TUTOR, course, UUID.randomUUID());
    assertEquals("respuesta-C", AiCallScope.with(attribution, () ->
        service.invoke(ModelFunction.TUTOR, "system", "user", Duration.ofSeconds(5))).text());
    assertEquals(3, count());
    assertEquals(List.of("provider-a", "provider-b", "provider-c"), jdbc.queryForList(
        "select provider from llm.ai_call_log where request_id = ? order by attempt_sequence",
        String.class, request.toString()));
    assertEquals(List.of("GLOBAL", "COURSE", "GLOBAL"), jdbc.queryForList(
        "select credential_scope::text from llm.ai_call_log where request_id = ? order by attempt_sequence",
        String.class, request.toString()));
    assertEquals(List.of("FAILED", "FAILED", "VALID"), jdbc.queryForList(
        "select outcome from llm.ai_call_log where request_id = ? order by attempt_sequence",
        String.class, request.toString()));
    assertEquals(1, jdbc.queryForObject("select count(distinct gateway_operation_id) from llm.ai_call_log where request_id = ?",
        Integer.class, request.toString()));
    assertEquals(3, jdbc.queryForObject("select count(distinct deployment_id) from llm.ai_call_log where request_id = ?",
        Integer.class, request.toString()));
    assertEquals(3, jdbc.queryForObject("select count(distinct credential_id) from llm.ai_call_log where request_id = ?",
        Integer.class, request.toString()));
    assertEquals(0, jdbc.queryForObject("select count(*) from llm.ai_call_log where request_id = ? and economic_operation_id is not null",
        Integer.class, request.toString()));
    verifyNoInteractions(legacy);
  }

  @Test
  void tutorCannotFailoverAroundAnEconomicPersistenceFailure() {
    var physical = mock(PhysicalAttemptPort.class);
    when(physical.prepare(any())).thenThrow(new EconomicFailure(EconomicFailure.Reason.PERSISTENCE_UNAVAILABLE));
    configure(physical, true);
    var service = tutorChain();
    assertThrows(EconomicFailure.class, () -> AiCallScope.with(
        new AiCallAttribution(AiCallDomain.TUTOR, course, UUID.randomUUID()),
        () -> service.invoke(ModelFunction.TUTOR, "system", "user", Duration.ofSeconds(5))));
    verify(physical, times(1)).prepare(any());
    assertEquals(0, count());
    verifyNoInteractions(legacy);
  }

  private ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService tutorChain() {
    var registry = mock(ProviderRegistry.class);
    var repository = mock(ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.class);
    var chains = mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort.class);
    var eligibility = mock(ar.edu.utn.frc.tup.piv.llm.application.service.CandidateEligibilityService.class);
    var candidates = new java.util.ArrayList<ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort.ModelCandidate>();
    for (int index = 0; index < 3; index++) {
      String providerKey = List.of("provider-a", "provider-b", "provider-c").get(index);
      String model = request + "-" + index;
      UUID deploymentId = UUID.randomUUID();
      var resolved = new ProviderCredentialPort.Credential(
          new ProviderCredentialPort.CredentialIdentity(UUID.randomUUID(), providerKey, "synthetic"),
          new ProviderCredentialPort.CredentialSecrets(new byte[] {1}, new byte[] {2}, "mask"),
          new ProviderCredentialPort.CredentialStatus(Map.of(), "ACTIVE", Instant.now(), index == 1 ? course : null, null));
      var candidate = new ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort.ModelCandidate(index,
          new ModelDeploymentSummary(deploymentId, providerKey, model, "1", "ENABLED"), resolved.id());
      candidates.add(candidate);
      when(eligibility.isEligible(candidate)).thenReturn(true);
      var target = new ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.Deployment(
          new ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.DeploymentIdentity(
              deploymentId, resolved.id(), providerKey, "synthetic", model),
          new ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.DeploymentStatus(
              "ACTIVE", Instant.now(), index + 1, null, Map.of()));
      when(repository.runtimeDeployment(deploymentId)).thenReturn(java.util.Optional.of(target));
      when(repository.get(resolved.id())).thenReturn(java.util.Optional.of(resolved));
      var fake = mock(AiProviderAdapter.class);
      when(registry.required(providerKey)).thenReturn(fake);
      if (index < 2) {
        when(fake.invoke(any(), any())).thenThrow(new ProviderException("PROVIDER_HTTP_" + (index == 0 ? 503 : 429),
            "synthetic", null, ProviderFailure.http(index == 0 ? 503 : 429)));
      } else {
        when(fake.invoke(any(), any())).thenReturn(new ProviderReply("respuesta-C", 9, 4, null));
      }
    }
    when(chains.loadRuntime(ModelFunction.TUTOR, course)).thenReturn(
        new ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort.RuntimeChain(ModelFunction.TUTOR, true, candidates));
    return ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationServiceTestFactory.create(
        mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort.class),
        mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort.class),
        List.of(new ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.LangChain4jModelAdapter(repository,
            new ProviderInvocationGateway(registry, secrets), 2048, 2048, 8192)), executor, chains,
        eligibility);
  }

  @Test
  void connectedLogicalOperationUsesTheRealSelectorAndOneCanonicalAuthorizationPerAttempt() {
    var command = logicalCommand();
    var service = tutorChain();
    var core = logicalCore(ledger);
    assertEquals("respuesta-C", core.executeOperation(command, Duration.ofSeconds(5), () ->
        AiCallScope.with(command.attribution(), () ->
            service.invoke(ModelFunction.TUTOR, "system", "user", Duration.ofSeconds(5)))).text());
    assertEquals(3, count());
    assertEquals("CONFIRMED", logicalState(command));
    assertEquals(1, jdbc.queryForObject("select count(distinct economic_operation_id) from llm.ai_call_log where request_id = ?",
        Integer.class, request.toString()));
    assertEquals(1, jdbc.queryForObject("select count(*) from llm.gateway_economic_events e"
        + " join llm.gateway_economic_operations o on o.id = e.operation_id where o.idempotency_key = ?"
        + " and e.event_type = 'CONFIRMED'", Integer.class, command.key().idempotencyKey()));
    assertThrows(EconomicFailure.class, () -> core.executeOperation(command, Duration.ofSeconds(5), () -> fail("replay dispatched")));
    assertEquals(3, count());
    verifyNoInteractions(legacy);
    assertNull(GatewayPhysicalScope.currentOperation());
  }

  @Test
  void theRoutingReasonOfThePolicyReachesEveryRowOnTheLogicalPath() {
    // La operación lógica autoriza por el ledger y no por el Request: el motivo
    // viaja en el intento para que fallback-usage cuente también estos respaldos.
    var command = logicalCommand();
    var service = tutorChain();
    logicalCore(ledger).executeOperation(command, Duration.ofSeconds(5), () ->
        AiCallScope.with(command.attribution(), () ->
            RoutingReasonScope.with(ar.edu.utn.frc.tup.piv.llm.domain.policy.RoutingReason.ORG_FALLBACK, () ->
                service.invoke(ModelFunction.TUTOR, "system", "user", Duration.ofSeconds(5)))));

    assertEquals(List.of("ORG_FALLBACK"), jdbc.queryForList(
        "select distinct coalesce(routing_reason, 'NULL') from llm.ai_call_log where request_id = ?",
        String.class, request.toString()));
  }

  @Test
  void connectedOperationReleasesOnlyWhenNothingWasAuthorized() {
    var command = logicalCommand();
    var service = tutorChain();
    when(secrets.resolve(any())).thenThrow(
        new ar.edu.utn.frc.tup.piv.llm.application.exception.SecretStoreUnavailableException(new IllegalStateException("synthetic")));
    assertThrows(RuntimeException.class, () -> logicalCore(ledger).executeOperation(command, Duration.ofSeconds(5),
        () -> AiCallScope.with(command.attribution(), () ->
            service.invoke(ModelFunction.TUTOR, "system", "user", Duration.ofSeconds(5)))));
    assertEquals("RELEASED", logicalState(command));
    assertEquals(0, count());
    verifyNoInteractions(legacy);
  }

  @Test
  void lostLogicalAuthorizationAcknowledgementRetainsExposureWithoutDispatch() {
    var command = logicalCommand();
    var broken = spy(ledger);
    doAnswer(invocation -> {
      invocation.callRealMethod();
      throw new EconomicFailure(EconomicFailure.Reason.PERSISTENCE_UNAVAILABLE);
    }).when(broken).authorize(any(), any());
    var service = tutorChain();
    assertThrows(EconomicFailure.class, () -> logicalCore(broken).executeOperation(command, Duration.ofSeconds(5),
        () -> AiCallScope.with(command.attribution(), () ->
            service.invoke(ModelFunction.TUTOR, "system", "user", Duration.ofSeconds(5)))));
    assertEquals("EXPOSED", logicalState(command));
    assertEquals(1, count());
    assertEquals("AUTHORIZED", row().get("attempt_state"));
    verifyNoInteractions(legacy);
  }

  private GatewayEconomicExecutor logicalCore(ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort port) {
    return new GatewayEconomicExecutor(port, ledger, new EconomicTelemetry(new SimpleMeterRegistry()), true, true);
  }

  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.CsvSource({"SOCIAL_MODERATION,true", "SOCIAL_MODERATION_QUEUE,true",
      "SOCIAL_MODERATION_BATCH,true", "SOCIAL_MODERATION,false", "SOCIAL_MODERATION_QUEUE,false", "SOCIAL_MODERATION_BATCH,false"})
  void moderationHttpHasOneDurableFactOrOneLegacyWriteButNeverBoth(ModelFunction function, boolean enabled) {
    var server = new com.github.tomakehurst.wiremock.WireMockServer(
        com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig().bindAddress("127.0.0.1").dynamicPort());
    server.start();
    try {
      server.stubFor(com.github.tomakehurst.wiremock.client.WireMock.post(
          com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo("/v1/moderations")).willReturn(
              com.github.tomakehurst.wiremock.client.WireMock.aResponse().withHeader("Content-Type", "application/json")
                  .withBody("{\"results\":[{\"flagged\":false}]}")));
      configure(ledger, enabled);
      var adapter = new ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.OpenAiModerationAdapter(
          "http://127.0.0.1:" + server.port(), "synthetic", "omni-moderation-latest", 2000);
      var classifier = new ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.gateway.GatewayModerationClassifier(
          adapter, executor, function, Duration.ofSeconds(5));
      var attribution = new AiCallAttribution(AiCallDomain.MODERATION, course, null);
      AiCallScope.with(attribution, () -> classifier.classify(
          new ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest("synthetic", List.of(), course.toString(), "STUDENT")));
      if (enabled) {
        assertEquals(1, count());
        assertEquals(function.name(), row().get("function_key"));
        assertEquals("VALID", row().get("outcome"));
        assertNull(row().get("input_tokens"));
        assertNull(row().get("cost_usd"));
        assertNull(row().get("credential_id"));
        assertEquals(Boolean.TRUE, row().get("course_ai_enabled"));
        verifyNoInteractions(legacy);
      } else {
        assertEquals(0, count());
        verify(legacy).save(any());
      }
      server.verify(1, com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor(
          com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo("/v1/moderations")));
    } finally {
      server.stop();
    }
  }

  private ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.LogicalOperation logicalCommand() {
    var student = UUID.randomUUID();
    var account = new ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicAccount(
        ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicAccount.Kind.STUDENT, course, student);
    jdbc.update("insert into llm.course_organizations(course_id,organization_id) values (?,'a0000000-0000-4000-8000-000000000001') on conflict do nothing", course);
    jdbc.update("insert into llm.course_ai_budget(course_cohort_id,version,total_usd,created_by) values (?,1,10,?)",
        course, student);
    jdbc.update("insert into llm.student_ai_allocation"
        + "(course_cohort_id,student_id,allocated_usd,source,idempotency_key,created_by)"
        + " values (?,?,1,'ADMIN_POOL',?,?)", course, student, UUID.randomUUID(), student);
    ledger.open(new ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort.AccountOpening(
        account, Instant.EPOCH, BigDecimal.ZERO, "synthetic-opening"));
    return new ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.LogicalOperation(
        new ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.LogicalOperation.Key(
            "practice-service", "tutor.model-invocation", request, "a".repeat(64)),
        account, new ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.LogicalOperation.Terms(
            ModelFunction.TUTOR, "synthetic", BigDecimal.ONE),
        new ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.LogicalOperation.Trace(
            request.toString(), MDC.get(TraceContext.TRACEPARENT_MDC_KEY)),
        new AiCallAttribution(AiCallDomain.TUTOR, course, student));
  }

  private String logicalState(ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.LogicalOperation command) {
    return jdbc.queryForObject("select state from llm.gateway_economic_operations where idempotency_key = ?",
        String.class, command.key().idempotencyKey());
  }

  private ProviderReply run(Duration timeout, Consumer<ProviderReply> validator) {
    Supplier<ProviderReply> call = () -> boundary.invoke(deployment, credential,
        new ProviderInvocation(request.toString(), "prompt", new InferenceSettings("v2", null, null, null, null, false, 32),
            timeout, null, false));
    var spec = new GatewayExecutor.Spec<>(new GatewayExecutor.Target(ModelFunction.EVALUATOR, "openai", request.toString()),
        new GatewayExecutor.Execution<>(2, timeout, new GatewayExecutor.Callbacks<>(call,
            result -> new int[] {result.inputTokens(), result.outputTokens()}, validator)),
        new GatewayExecutor.FailurePolicy("timeout", "synthetic-failure", ModelTimeoutException::new, false));
    return executor.run(spec);
  }

  private ProviderCredentialPort.Credential credential(UUID owner) {
    return new ProviderCredentialPort.Credential(new ProviderCredentialPort.CredentialIdentity(UUID.randomUUID(), "openai", "synthetic"),
        new ProviderCredentialPort.CredentialSecrets(new byte[] {1}, new byte[] {2}, "mask"),
        new ProviderCredentialPort.CredentialStatus(Map.of(), "ACTIVE", Instant.now(), owner, null));
  }

  private int count() {
    return jdbc.queryForObject("select count(*) from llm.ai_call_log where request_id = ?", Integer.class, request.toString());
  }

  private Map<String, Object> row() {
    return jdbc.queryForMap("select * from llm.ai_call_log where request_id = ?", request.toString());
  }
}
