package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.credits.JdbcCreditQueryAdapter;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.JdbcEconomicLedgerAdapter;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits.JdbcCreditProvenanceAdapter;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits.JdbcFundingRequests;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits.JdbcFundingAdministration;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits.JdbcFundingApprovals;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CheckpointRejectedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditProvenancePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingRequestPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingRequestRejectedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingRequestRejectedException.Reason;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingAdministrationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingApprovalPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketCapacityPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketPurchaseEvidencePort;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits.JdbcMarketCapacity;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits.JdbcCreditEconomyQueries;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits.JdbcFundingBacking;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingBackingPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.VaultSecret;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.CredentialRevision;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicAccount;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.LogicalOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PhysicalEvidence;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.TokenUsage;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CreditHistoryQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.IdempotencyConflictException;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.Map;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** Real PostgreSQL cutover and transactional writer tracking. */
class CreditProvenanceIT {
  private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(
      DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));
  private JdbcTemplate jdbc;
  private UUID course;
  private UUID organization;
  private UUID student;
  private UUID actor;

  @Test
  void authorizedHttpContributionCommitsOnceAndVersionConflictLeavesBudgetUnchanged() throws Exception {
    enroll();
    managedFixture();
    funding().configureLimit(new FundingRequestPort.LimitChange(context(), "COHORT", course, BigDecimal.ONE, 0));
    UUID teacher = funding().request(request(credential(), "0.10", context()));
    approvedFundingFixture(teacher);
    var mapper = new ObjectMapper();
    var manager = new DataSourceTransactionManager(jdbc.getDataSource());
    var credentials = new ProviderCredentialRepository(jdbc, mapper);
    var repository = org.mockito.Mockito.spy(new ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseBudgetRepository(jdbc));
    var service = new ar.edu.utn.frc.tup.piv.llm.application.service.CreditFundingService(
        new JdbcFundingAdministration(jdbc, manager, repository, mapper), funding(), approvals(),
        new JdbcFundingBacking(jdbc, manager, credentials, mapper), credentials);
    var properties = new ar.edu.utn.frc.tup.p4.authz.AuthzProperties();
    properties.setMode(ar.edu.utn.frc.tup.p4.authz.AuthzProperties.Mode.ON);
    var organizations = new ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext();
    var member = new java.util.concurrent.atomic.AtomicReference<>(
        new ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort.Membership("PROFESSOR", "ACTIVE", true, true));
    var authorization = new ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CreditEconomyAuthorization(
        id -> new ar.edu.utn.frc.tup.p4.authz.PermissionSnapshot(id, organization, 1, java.util.Set.of(
            "llm.funding-admin.write", "llm.budget-admin.write", "llm.budget.write", "llm.funding.request",
            "llm.funding.approve", "llm.funding-backing.write", "llm.funding-limits.write", "llm.budget.read",
            "llm.funding-origin.read", "llm.my-budget.read")),
        properties, organizations, id -> java.util.Optional.of(organization),
        (cohort, user, caller) -> member.get());
    var principal = org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated(actor.toString(), null, List.of());
    principal.setDetails(new ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails(actor.toString(), "http-postgres",
        "00-11111111111111111111111111111111-1111111111111111-01", java.util.Set.of("ADMIN")));
    org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(principal);
    var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(
        new ar.edu.utn.frc.tup.piv.llm.adapter.in.web.CreditFundingController(authorization, service),
        new ar.edu.utn.frc.tup.piv.llm.adapter.in.web.CreditEconomyController(authorization, new JdbcCreditEconomyQueries(jdbc, manager)))
        .setControllerAdvice(new ar.edu.utn.frc.tup.piv.llm.adapter.in.web.CreditEconomyAdvice(),
            new ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ApiExceptionHandler()).build();
    try (var ignored = organizations.bindOrganization(organization)) {
      UUID key = UUID.randomUUID();
      for (int replay = 0; replay < 2; replay++) {
        mvc.perform(httpContribution(key, "1.2000", 2)).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
      }
      mvc.perform(httpContribution(UUID.randomUUID(), "1.3000", 2))
          .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isConflict());
      assertThat(sourceFunding("ADMIN")).isEqualByComparingTo("0.2");
      assertThat(sourceFunding("TEACHER")).isEqualByComparingTo("0.10");
      assertThat(jdbc.queryForObject("select count(*) from llm.course_ai_budget where course_cohort_id=?", Integer.class, course)).isEqualTo(3);
      assertThat(jdbc.queryForObject("select llm.credit_positions_match(?)", Boolean.class, course)).isTrue();
      long commandsBeforeFailure = count("credit_commands");
      org.mockito.Mockito.doAnswer(invocation -> {
        invocation.callRealMethod();
        throw new org.springframework.dao.DataAccessResourceFailureException("synthetic-after-projection-failure");
      }).when(repository).appendBudget(org.mockito.ArgumentMatchers.eq(course), org.mockito.ArgumentMatchers.anyInt(),
          org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
      mvc.perform(httpContribution(UUID.randomUUID(), "1.2500", 3))
          .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isServiceUnavailable());
      assertThat(sourceFunding("ADMIN")).isEqualByComparingTo("0.2");
      assertThat(count("credit_commands")).isEqualTo(commandsBeforeFailure);
      UUID personal = credential().id();
      UUID requestKey = UUID.randomUUID();
      var requestBody = Map.of("credential", personal.toString(), "amount_usd", "0.05", "evidence", "owned-request");
      var result = mvc.perform(httpCommand("requests", requestKey, mapper.writeValueAsString(requestBody)))
          .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()).andReturn();
      UUID requested = UUID.fromString(mapper.readTree(result.getResponse().getContentAsString()).path("id").asText());
      mvc.perform(httpCommand("decisions", UUID.randomUUID(), mapper.writeValueAsString(Map.of(
          "source", requested, "approve", true, "source_version", 1, "cohort_version", 3, "evidence", "approval"))))
          .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
      assertThat(sourceFunding("TEACHER")).isEqualByComparingTo("0.15");
      for (var transition : List.of(Map.of("state", "FROZEN", "version", 2), Map.of("state", "ACTIVE", "version", 3))) {
        var transitionBody = new java.util.HashMap<String, Object>(Map.of("source", requested, "state", transition.get("state"),
            "source_version", transition.get("version"), "cohort_version", 4, "evidence", "approved-backing"));
        if (transition.get("state").equals("ACTIVE")) {
          transitionBody.put("credential", personal);
        }
        mvc.perform(httpCommand("backing", UUID.randomUUID(), mapper.writeValueAsString(transitionBody)))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
      }
      assertThat(sourceFunding("TEACHER")).isEqualByComparingTo("0.15");
      mvc.perform(httpCommand("backing", UUID.randomUUID(), mapper.writeValueAsString(Map.of(
          "source", requested, "state", "FROZEN", "source_version", 4, "cohort_version", 4, "evidence", "freeze"))))
          .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
      mvc.perform(httpCommand("substitutions", UUID.randomUUID(), mapper.writeValueAsString(Map.of(
          "source", requested, "amount_usd", "0.02", "source_version", 5, "cohort_version", 4, "evidence", "replacement"))))
          .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
      assertThat(sourceFunding("TEACHER")).isEqualByComparingTo("0.13");
      assertThat(sourceFunding("ADMIN")).isEqualByComparingTo("0.22");
      for (String terminal : List.of("cancellations", "decisions")) {
        result = mvc.perform(httpCommand("requests", UUID.randomUUID(), mapper.writeValueAsString(requestBody)))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()).andReturn();
        UUID pending = UUID.fromString(mapper.readTree(result.getResponse().getContentAsString()).path("id").asText());
        var payload = terminal.equals("cancellations") ? Map.of("source", pending, "evidence", "cancel-owned")
            : Map.of("source", pending, "approve", false, "source_version", 1, "cohort_version", 5, "evidence", "reject");
        mvc.perform(httpCommand(terminal, UUID.randomUUID(), mapper.writeValueAsString(payload)))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
      }
      mvc.perform(httpCommand("limits", UUID.randomUUID(), mapper.writeValueAsString(Map.of(
          "kind", "COHORT", "subject", course, "amount_usd", "0.2", "version", 1, "evidence", "explicit-limit"))))
          .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
      long sourcesBeforeRotation = count("credit_funding_sources");
      jdbc.update("update llm.provider_credentials set public_configuration='{\"rotation\":\"test\"}'::jsonb where id=?", personal);
      result = mvc.perform(httpCommand("requests", requestKey, mapper.writeValueAsString(requestBody)))
          .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()).andReturn();
      assertThat(mapper.readTree(result.getResponse().getContentAsString()).path("id").asText()).isEqualTo(requested.toString());
      assertThat(count("credit_funding_sources")).isEqualTo(sourcesBeforeRotation);
      UUID otherOwner = UUID.randomUUID();
      var foreign = credentials.create(new ProviderCredentialPort.StoredCredential(
          new ProviderCredentialPort.CredentialIdentity(UUID.randomUUID(), "fake", "other-owner"), null, Map.of(),
          new VaultSecret("test/foreign/not-accessed", 1), "test-mask", otherOwner), otherOwner);
      mvc.perform(httpCommand("requests", UUID.randomUUID(), mapper.writeValueAsString(Map.of(
          "credential", foreign.id(), "amount_usd", "0.01", "evidence", "foreign-key-request"))))
          .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNotFound());
      assertThat(count("credit_funding_sources")).isEqualTo(sourcesBeforeRotation);
      assertThat(jdbc.queryForObject("select llm.credit_positions_match(?)", Boolean.class, course)).isTrue();
      long commandsBeforeReads = count("credit_commands");
      for (String read : List.of("economy", "funding/economy", "funding/sources", "funding/limits", "funding/requests/me", "students/" + student)) {
        mvc.perform(httpRead(read)).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
      }
      member.set(new ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort.Membership("STUDENT", "ACTIVE", true, false));
      var learner = org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated(student.toString(), null, List.of());
      learner.setDetails(new ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails(student.toString(), "http-postgres",
          "00-11111111111111111111111111111111-1111111111111111-01", java.util.Set.of("STUDENT")));
      org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(learner);
      mvc.perform(httpRead("me")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
          .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.student_id").value(student.toString()))
          .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.balance.available").value("10000.000"));
      mvc.perform(httpRead("me/history")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
      assertThat(count("credit_commands")).isEqualTo(commandsBeforeReads);
    } finally {
      org.springframework.security.core.context.SecurityContextHolder.clearContext();
    }
  }

  private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder httpRead(String operation) {
    return org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/llm/v2/credits/courses/" + course + "/" + operation)
        .header("X-Principal-Type", "user").header("X-User-Id", org.springframework.security.core.context.SecurityContextHolder.getContext()
            .getAuthentication().getName()).header("X-Organization-Id", organization).header("X-Request-Id", "http-postgres")
        .header("traceparent", "00-11111111111111111111111111111111-1111111111111111-01");
  }

  private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder httpContribution(UUID key, String amount, long version) {
    return httpCommand("admin-contribution", key,
        "{\"amount_usd\":\"" + amount + "\",\"version\":" + version + ",\"evidence\":\"approved-http-reference\"}");
  }

  private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder httpCommand(String operation, UUID key, String body) {
    return org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
        "/api/llm/v2/credits/courses/" + course + "/funding/" + operation)
        .header("Idempotency-Key", key).header("X-Principal-Type", "user").header("X-User-Id", actor)
        .header("X-Organization-Id", organization).header("X-Request-Id", "http-postgres").header("traceparent", "00-11111111111111111111111111111111-1111111111111111-01")
        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
        .content(body);
  }

  @BeforeAll
  static void migrate() {
    POSTGRES.start();
    Flyway.configure()
        .placeholders(java.util.Map.of("existing_data_organization_id", "a0000000-0000-4000-8000-000000000001")).dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
        .schemas("llm").defaultSchema("llm").load().migrate();
  }

  @AfterAll
  static void stop() {
    POSTGRES.stop();
  }

  @BeforeEach
  void seed() {
    jdbc = new JdbcTemplate(new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
    course = UUID.randomUUID();
    organization = UUID.randomUUID();
    student = UUID.randomUUID();
    actor = UUID.randomUUID();
    jdbc.update("insert into llm.course_organizations(course_id,organization_id) values (?,?)", course, organization);
    budget(1, "1");
    allocation("0.10");
  }

  @Test
  void legacyStaysUnenrolledAndCheckpointReplaysWithoutInventingOrigin() {
    assertThat(count("credit_commands")).isZero();
    enroll();
    long commands = count("credit_commands");
    enroll();
    assertThat(count("credit_commands")).isEqualTo(commands);
    assertThat(count("credit_funding_sources")).isEqualTo(1);
    assertThat(jdbc.queryForObject("select kind from llm.credit_funding_sources where course_cohort_id=?",
        String.class, course)).isEqualTo("LEGACY_UNKNOWN");
    assertThat(position("allocated_usd", student)).isEqualByComparingTo("0.10");
    assertThat(position("funding_usd", null)).isEqualByComparingTo("1");
    assertThat(jdbc.queryForObject("select opening_snapshot->'budget'->>'total_usd' from llm.credit_economy_cohorts"
        + " where course_cohort_id=?", String.class, course)).isEqualTo("1.0000");
    assertThatThrownBy(() -> jdbc.update("update llm.credit_economy_cohorts set checkpoint_reference='changed' where course_cohort_id=?", course))
        .isInstanceOf(RuntimeException.class);
  }

  @Test
  void existingBudgetAndAllocationWritersTrackInTheSameTransaction() {
    enroll();
    budget(2, "2");
    allocation("0.15");
    allocation("0.12");
    assertThat(position("funding_usd", null)).isEqualByComparingTo("2");
    assertThat(position("allocated_usd", student)).isEqualByComparingTo("0.12");
    var transactions = new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
    assertThatThrownBy(() -> transactions.execute(status -> {
      allocation("0.20");
      throw new IllegalStateException("synthetic rollback");
    })).isInstanceOf(IllegalStateException.class);
    assertThat(position("allocated_usd", student)).isEqualByComparingTo("0.12");
  }

  @Test
  void trackingWritersPreserveAuthenticatedCorrelation() {
    enroll();
    var identity = humanActor();
    new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource())).executeWithoutResult(status -> {
      new ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseBudgetRepository(jdbc)
          .appendBudget(course, 2, new BigDecimal("2"), "correlated tracking", identity);
    });
    assertThat(jdbc.queryForMap("select actor_user_id,request_id,traceparent from llm.credit_commands"
        + " where course_cohort_id=? and operation='tracking.course_ai_budget'", course))
        .containsEntry("actor_user_id", actor).containsEntry("request_id", identity.requestId())
        .containsEntry("traceparent", identity.traceparent());
    // Transaction-local context must never leak into the next writer.
    assertThat(jdbc.queryForObject("select nullif(current_setting('llm.credit_request',true),'')", String.class)).isNull();
    new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource())).executeWithoutResult(status -> {
      new ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseBudgetRepository(jdbc).appendAllocations(
          "PROFESSOR_ASSIGNMENT", List.of(new ar.edu.utn.frc.tup.piv.llm.application.model.NewAllocation(
              course, student, new BigDecimal("0.2"), "correlated allocation", UUID.randomUUID(), identity)));
    });
    assertThat(jdbc.queryForMap("select actor_user_id,request_id,traceparent from llm.credit_commands"
        + " where course_cohort_id=? and operation='tracking.student_ai_allocation'", course))
        .containsEntry("actor_user_id", actor).containsEntry("request_id", identity.requestId())
        .containsEntry("traceparent", identity.traceparent());
  }

  @Test
  void unknownOrganizationAndChangedCheckpointEvidenceAreRejected() {
    assertThatThrownBy(() -> jdbc.queryForObject("select llm.credit_import_cohort(?,?,?,'request','trace')",
        Object.class, course, UUID.randomUUID(), "evidence")).isInstanceOf(RuntimeException.class);
    assertThat(count("credit_economy_cohorts")).isZero();
    enroll();
    assertThatThrownBy(() -> jdbc.queryForObject("select llm.credit_import_cohort(?,?,?,'request','trace')",
        Object.class, course, organization, "changed")).isInstanceOf(RuntimeException.class);
  }

  @Test
  void commandsAndPostingsAreImmutableAndDoNotInventHumanActors() {
    enroll();
    assertThat(jdbc.queryForObject("select count(*) from llm.credit_commands where course_cohort_id=? and actor_user_id is not null",
        Long.class, course)).isZero();
    assertThatThrownBy(() -> jdbc.update("delete from llm.credit_postings where course_cohort_id=?", course))
        .isInstanceOf(RuntimeException.class);
    assertThatThrownBy(() -> jdbc.update("update llm.credit_commands set result='{}'::jsonb where course_cohort_id=?", course))
        .isInstanceOf(RuntimeException.class);
    assertThatThrownBy(() -> jdbc.update("insert into llm.credit_postings"
        + "(command_id,course_cohort_id,lot_id,dimension,delta_usd,reference_type,reference_id)"
        + " select command_id,course_cohort_id,lot_id,'FUNDING',1,'late-append',? from llm.credit_postings"
        + " where course_cohort_id=? limit 1", UUID.randomUUID(), course)).isInstanceOf(RuntimeException.class);
  }

  @Test
  void checkpointAdapterIsExplicitAndReadsAreTenantBound() {
    var adapter = new JdbcCreditProvenanceAdapter(jdbc, new DataSourceTransactionManager(jdbc.getDataSource()));
    var scope = new CreditProvenancePort.Scope(organization, course);
    assertThat(adapter.positions(scope)).isEmpty();
    assertThat(count("credit_economy_cohorts")).isZero();
    adapter.checkpoint(new CreditProvenancePort.Checkpoint(scope, "approved-test-cut", "checkpoint-test",
        "00-11111111111111111111111111111111-1111111111111111-01"));
    assertThat(adapter.positions(scope)).hasSize(2);
    assertThat(adapter.positions(new CreditProvenancePort.Scope(UUID.randomUUID(), course))).isEmpty();
    assertThatThrownBy(() -> jdbc.update("update llm.credit_economy_cohorts set mode='MANAGED' where course_cohort_id=?", course))
        .isInstanceOf(RuntimeException.class);
  }

  @Test
  void checkpointPreconditionsAreNamedConflictsAndTheModeReaderFollowsTheCohort() {
    var adapter = new JdbcCreditProvenanceAdapter(jdbc, new DataSourceTransactionManager(jdbc.getDataSource()));
    var modes = new ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits.JdbcCreditEconomyModes(jdbc);
    var scope = new CreditProvenancePort.Scope(organization, course);
    var foreign = new CreditProvenancePort.Scope(UUID.randomUUID(), course);
    String trace = "00-11111111111111111111111111111111-1111111111111111-01";
    // Sin proyección de la organización: conflicto con nombre, sin escribir nada.
    assertThatThrownBy(() -> adapter.checkpoint(new CreditProvenancePort.Checkpoint(foreign, "cut", "req", trace)))
        .isInstanceOfSatisfying(CheckpointRejectedException.class, failure ->
            assertThat(failure.reason()).isEqualTo(CheckpointRejectedException.Reason.ORGANIZATION_UNVERIFIED));
    assertThat(count("credit_economy_cohorts")).isZero();
    assertThat(modes.managed(course)).isFalse();
    adapter.checkpoint(new CreditProvenancePort.Checkpoint(scope, "cut", "req", trace));
    long commands = count("credit_commands");
    // La misma referencia es replay; otra referencia, conflicto. El orden es
    // el de credit_import_cohort: primero la proyección de la organización.
    adapter.checkpoint(new CreditProvenancePort.Checkpoint(scope, "cut", "req-replay", trace));
    assertThat(count("credit_commands")).isEqualTo(commands);
    assertThatThrownBy(() -> adapter.checkpoint(new CreditProvenancePort.Checkpoint(scope, "another-cut", "req", trace)))
        .isInstanceOfSatisfying(CheckpointRejectedException.class, failure ->
            assertThat(failure.reason()).isEqualTo(CheckpointRejectedException.Reason.REFERENCE_CONFLICT));
    assertThatThrownBy(() -> adapter.checkpoint(new CreditProvenancePort.Checkpoint(foreign, "cut", "req", trace)))
        .isInstanceOfSatisfying(CheckpointRejectedException.class, failure ->
            assertThat(failure.reason()).isEqualTo(CheckpointRejectedException.Reason.ORGANIZATION_UNVERIFIED));
    // Un replay sin proyección tampoco llega a la función como integridad.
    jdbc.update("delete from llm.course_organizations where course_id=?", course);
    assertThatThrownBy(() -> adapter.checkpoint(new CreditProvenancePort.Checkpoint(scope, "cut", "req-again", trace)))
        .isInstanceOfSatisfying(CheckpointRejectedException.class, failure ->
            assertThat(failure.reason()).isEqualTo(CheckpointRejectedException.Reason.ORGANIZATION_UNVERIFIED));
    jdbc.update("insert into llm.course_organizations(course_id,organization_id) values (?,?)", course, organization);
    assertThat(jdbc.queryForObject("select checkpoint_reference from llm.credit_economy_cohorts where course_cohort_id=?",
        String.class, course)).isEqualTo("cut");
    // TRACKING sigue siendo V1 para el gateway; MANAGED no.
    assertThat(modes.managed(course)).isFalse();
    jdbc.update("update llm.credit_economy_cohorts set mode='MANAGED',transition_reference='approved-managed-test'"
        + " where course_cohort_id=?", course);
    assertThat(modes.managed(course)).isTrue();
    assertThat(modes.managed(UUID.randomUUID())).isFalse();
    // Ningún comando vuelve a TRACKING: un MANAGED leído no se relee.
    jdbc.update("update llm.credit_economy_cohorts set mode='TRACKING' where course_cohort_id=?", course);
    assertThat(modes.managed(course)).isTrue();
  }

  @Test
  void canonicalReservationReleaseAndConfirmationReconcileWithoutPhysicalCostMixing() {
    enroll();
    managedFixture();
    var ledger = new JdbcEconomicLedgerAdapter(jdbc, new DataSourceTransactionManager(jdbc.getDataSource()));
    var account = new EconomicAccount(EconomicAccount.Kind.STUDENT, course, student);
    ledger.open(new EconomicLedgerPort.AccountOpening(account, Instant.EPOCH, new BigDecimal("0.02"), "test-opening"));
    assertThat(position("consumed_usd", student)).isEqualByComparingTo("0.02");
    var released = ledger.reserve(operation(account), Duration.ofMinutes(1));
    assertThat(position("reserved_usd", student)).isEqualByComparingTo("0.03");
    ledger.release(released.claim());
    ledger.release(released.claim());
    assertThat(position("reserved_usd", student)).isZero();
    var held = ledger.reserve(operation(account), Duration.ofMinutes(1));
    var attempt = new EconomicLedgerPort.Attempt(UUID.randomUUID(), 1,
        new EconomicLedgerPort.Target("synthetic-provider", "synthetic-model", UUID.randomUUID()), null);
    ledger.authorize(held.claim(), attempt);
    ledger.record(attempt.id(), new PhysicalEvidence(PhysicalEvidence.Outcome.VALID, TokenUsage.unknown(), 10));
    ledger.confirm(held.claim(), attempt.id());
    ledger.confirm(held.claim(), attempt.id());
    assertThat(position("reserved_usd", student)).isZero();
    assertThat(position("consumed_usd", student)).isEqualByComparingTo("0.05");
    assertThat(position("allocated_usd", student)).isEqualByComparingTo("0.10");
  }

  @Test
  void managedFifoPinsBothSourcesAndSettlesFrozenExposureWithoutAllowingNewDispatch() {
    enroll();
    managedFixture();
    var funding = funding();
    funding.configureLimit(new FundingRequestPort.LimitChange(context(), "COHORT", course, BigDecimal.ONE, 0));
    UUID teacher = funding.request(request(credential(), "0.10", context()));
    approvedFundingFixture(teacher);
    teacherGrantFixture(teacher);
    var ledger = new JdbcEconomicLedgerAdapter(jdbc, new DataSourceTransactionManager(jdbc.getDataSource()));
    var account = new EconomicAccount(EconomicAccount.Kind.STUDENT, course, student);
    ledger.open(new EconomicLedgerPort.AccountOpening(account, Instant.EPOCH, BigDecimal.ZERO, "fifo-opening"));
    var held = ledger.reserve(operation(account, new BigDecimal("0.12")), Duration.ofMinutes(1));
    assertThat(sourcePosting("LEGACY_UNKNOWN", "RESERVATION")).isEqualByComparingTo("0.10");
    assertThat(sourcePosting("TEACHER", "RESERVATION")).isEqualByComparingTo("0.02");
    var attempt = new EconomicLedgerPort.Attempt(UUID.randomUUID(), 1,
        new EconomicLedgerPort.Target("synthetic-provider", "synthetic-model", UUID.randomUUID()), null);
    ledger.authorize(held.claim(), attempt);
    jdbc.update("update llm.credit_funding_sources set backing='FROZEN' where id=?", teacher);
    ledger.record(attempt.id(), new PhysicalEvidence(PhysicalEvidence.Outcome.VALID, TokenUsage.unknown(), 10));
    ledger.confirm(held.claim(), attempt.id());
    assertThat(sourcePosting("LEGACY_UNKNOWN", "CONSUMPTION")).isEqualByComparingTo("0.10");
    assertThat(sourcePosting("TEACHER", "CONSUMPTION")).isEqualByComparingTo("0.02");
    assertConsumptionDomainSurvivesSourceSplit(held.operationId());
    assertThat(sourcePosting("TEACHER", "RESERVATION")).isZero();
    assertThatThrownBy(() -> ledger.reserve(operation(account, new BigDecimal("0.01")), Duration.ofMinutes(1)))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure.class);
    jdbc.update("update llm.credit_funding_sources set backing='ACTIVE' where id=?", teacher);
    ledger.reserve(operation(account, new BigDecimal("0.01")), Duration.ofMinutes(1));
    assertThat(sourcePosting("TEACHER", "RESERVATION")).isEqualByComparingTo("0.01");
    assertThat(sourceFunding("TEACHER")).isEqualByComparingTo("0.10");
    assertThat(jdbc.queryForObject("select llm.credit_facts_match(?)", Boolean.class, course)).isTrue();
  }

  @Test
  void fixedHoldCannotAuthorizeAfterItsTeacherBackingFreezes() {
    enroll();
    managedFixture();
    var funding = funding();
    funding.configureLimit(new FundingRequestPort.LimitChange(context(), "COHORT", course, BigDecimal.ONE, 0));
    UUID teacher = funding.request(request(credential(), "0.10", context()));
    approvedFundingFixture(teacher);
    teacherGrantFixture(teacher);
    var ledger = new JdbcEconomicLedgerAdapter(jdbc, new DataSourceTransactionManager(jdbc.getDataSource()));
    var account = new EconomicAccount(EconomicAccount.Kind.STUDENT, course, student);
    ledger.open(new EconomicLedgerPort.AccountOpening(account, Instant.EPOCH, BigDecimal.ZERO, "fixed-freeze"));
    var held = ledger.reserve(operation(account, new BigDecimal("0.12")), Duration.ofMinutes(1));
    var attempt = new EconomicLedgerPort.Attempt(UUID.randomUUID(), 1,
        new EconomicLedgerPort.Target("synthetic-provider", "synthetic-model", UUID.randomUUID()), null);
    backing(jdbc).change(new FundingBackingPort.Change(context(), teacher, "FROZEN", null, 2, 2));
    assertThatThrownBy(() -> ledger.authorize(held.claim(), attempt))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure.class);
    assertThat(sourcePosting("TEACHER", "RESERVATION")).isEqualByComparingTo("0.02");
    backing(jdbc).substitute(new FundingBackingPort.Substitution(context(), teacher, new BigDecimal("0.10"), 3, 2));
    assertThat(ledger.authorize(held.claim(), attempt)).isTrue();
    assertThat(ledger.authorize(held.claim(), attempt)).isFalse();
  }

  @Test
  void providerCostCannotDispatchAgainstBackingFrozenAfterAdmission() {
    UUID source = teacherSetup();
    teacherGrantFixture(source);
    var ledger = new JdbcEconomicLedgerAdapter(jdbc, new DataSourceTransactionManager(jdbc.getDataSource()));
    var account = new EconomicAccount(EconomicAccount.Kind.STUDENT, course, student);
    ledger.open(new EconomicLedgerPort.AccountOpening(account, Instant.EPOCH, BigDecimal.ZERO, "cost-freeze"));
    var admitted = ledger.begin(costRequest("0.12"));
    backing(jdbc).change(new FundingBackingPort.Change(context(), source, "FROZEN", null, 2, 2));
    var attempt = costAttempt();
    assertThatThrownBy(() -> ledger.authorize(admitted.claim(), attempt, new BigDecimal("0.12")))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure.class);
    ledger.finish(admitted.claim());
    reconciles();
  }

  /** One FIXED fact split across two sources: v2 keeps one posting per lot, both with the fact's domain; v1 shows one row. */
  private void assertConsumptionDomainSurvivesSourceSplit(UUID operation) {
    assertThat(jdbc.queryForList("select distinct reference_type from llm.credit_postings where course_cohort_id=?"
        + " and dimension='CONSUMPTION' and reference_id=?", String.class, course, operation)).containsExactly("FIXED");
    var manager = new DataSourceTransactionManager(jdbc.getDataSource());
    var postings = new JdbcCreditEconomyQueries(jdbc, manager).history(context().checkpoint().scope(), student).stream()
        .filter(row -> "CONSUMPTION".equals(row.dimension())).toList();
    assertThat(postings).hasSize(2).allSatisfy(row -> assertThat(row.domain()).isEqualTo("tutor"));
    var rows = new JdbcCreditQueryAdapter(new NamedParameterJdbcTemplate(jdbc), manager).history(new CreditHistoryQuery(course,
        student, CreditHistoryQuery.View.MOVEMENTS, null, new CreditHistoryQuery.Page(null, 100),
        new CreditHistoryQuery.References(null, null))).items().stream().filter(row -> row.id().equals("fixed:" + operation)).toList();
    assertThat(rows).singleElement().satisfies(row -> assertThat(row.domain()).isEqualTo("tutor"));
  }

  private BigDecimal sourcePosting(String kind, String dimension) {
    return jdbc.queryForObject("select coalesce(sum(p.delta_usd),0) from llm.credit_postings p"
        + " join llm.credit_lots l on l.id=p.lot_id join llm.credit_funding_sources s on s.id=l.source_id"
        + " where p.course_cohort_id=? and s.kind=? and p.dimension=?", BigDecimal.class, course, kind, dimension);
  }

  @Test
  void lateCostCannotSpendUnreservedFrozenCreditsAndPurchaseCoversTheActualDeficit() {
    enroll();
    managedFixture();
    var manager = new DataSourceTransactionManager(jdbc.getDataSource());
    var ledger = new JdbcEconomicLedgerAdapter(jdbc, manager);
    var account = new EconomicAccount(EconomicAccount.Kind.STUDENT, course, student);
    ledger.open(new EconomicLedgerPort.AccountOpening(account, Instant.EPOCH, new BigDecimal("0.10"), "opening"));
    funding().configureLimit(new FundingRequestPort.LimitChange(context(), "COHORT", course, BigDecimal.ONE, 0));
    UUID teacher = funding().request(request(credential(), "0.10", context()));
    approvedFundingFixture(teacher);
    teacherGrantFixture(teacher);
    var trace = new LogicalOperation.Trace("late-cost", "00-11111111111111111111111111111111-1111111111111111-01");
    var attribution = new AiCallAttribution(AiCallDomain.TUTOR, course, student);
    var request = new ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCostLedgerPort.Request(account,
        new LogicalOperation.Key("test-service", "cost", UUID.randomUUID(), "a".repeat(64)), attribution,
        new ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCostLedgerPort.RequestTerms(
            new BigDecimal("0.02"), BigDecimal.ZERO, Instant.now().plusSeconds(60)), trace);
    var admitted = ledger.begin(request);
    var physical = new ar.edu.utn.frc.tup.piv.llm.application.port.out.PhysicalAttemptPort.Request(
        new ar.edu.utn.frc.tup.piv.llm.application.port.out.PhysicalAttemptPort.Operation(UUID.randomUUID(), ModelFunction.TUTOR, attribution, trace),
        new EconomicLedgerPort.Attempt(UUID.randomUUID(), 1, new EconomicLedgerPort.Target("fake", "fake", UUID.randomUUID()),
            new ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PriceSnapshot(BigDecimal.ONE, new BigDecimal("2"), "test-price", Instant.EPOCH)),
        Instant.now().plusSeconds(30));
    ledger.authorize(admitted.claim(), physical, new BigDecimal("0.02"));
    ledger.record(physical.attempt().id(), new PhysicalEvidence(PhysicalEvidence.Outcome.VALID,
        new TokenUsage(20, 0, TokenUsage.Quality.ESTIMATED), 10));
    ledger.finish(admitted.claim());
    new JdbcFundingBacking(jdbc, manager, new ProviderCredentialRepository(jdbc, new ObjectMapper()), new ObjectMapper())
        .change(new FundingBackingPort.Change(context(), teacher, "FROZEN", null, 2, 2));
    ledger.record(physical.attempt().id(), new PhysicalEvidence(PhysicalEvidence.Outcome.VALID,
        new TokenUsage(50, 0, TokenUsage.Quality.REPORTED), 10));
    assertThat(sourcePosting("TEACHER", "CONSUMPTION")).isEqualByComparingTo("0.02");
    var market = market();
    UUID cap = market.configureCap(new MarketCapacityPort.Cap(context(), "late-cost-cap", "DIRECT_PURCHASE", new BigDecimal("0.05"), 0));
    var purchase = order(cap, "cover-real-deficit", "0.05");
    market.reserve(purchase);
    market.deliver(purchase);
    var position = new JdbcCreditEconomyQueries(jdbc, manager).student(context().checkpoint().scope(), student);
    assertThat(position.acquired().free()).isEqualTo("2000.000");
    assertThat(position.restrictions().frozen()).isEqualTo("3000.000");
    assertThat(position.balance().available()).isEqualTo("5000.000");
    assertThat(position.balance().usable()).isEqualTo("2000.000");
    assertThat(jdbc.queryForObject("select llm.credit_positions_match(?) and llm.credit_facts_match(?)", Boolean.class, course, course)).isTrue();
  }

  @Test
  void managedAbsoluteAllocationAndLegacyTotalPreserveProjectionAndRejectUnsafeReductions() {
    enroll();
    managedFixture();
    var repository = new ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseBudgetRepository(jdbc);
    var transactions = new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
    transactions.executeWithoutResult(status -> {
      repository.lockCourse(course);
      repository.appendBudget(course, 2, new BigDecimal("1.2"), "institutional increase", humanActor());
      repository.appendAllocations("PROFESSOR_ASSIGNMENT", List.of(new ar.edu.utn.frc.tup.piv.llm.application.model.NewAllocation(
          course, student, new BigDecimal("0.2"), "grant", UUID.randomUUID(), humanActor())));
    });
    // Los writers legacy dejan en el journal la correlación real del pedido, no una derivada del id.
    for (String operation : List.of("credits.legacy.budget", "credits.allocation")) {
      assertThat(jdbc.queryForMap("select actor_user_id,request_id,traceparent from llm.credit_commands"
          + " where course_cohort_id=? and operation=? order by created_at desc limit 1", course, operation))
          .containsEntry("actor_user_id", actor)
          .containsEntry("request_id", "provenance-request")
          .containsEntry("traceparent", "00-22222222222222222222222222222222-2222222222222222-01");
    }
    assertThat(jdbc.queryForObject("select sum(allocated_usd) from llm.credit_lot_positions where course_cohort_id=?"
        + " and student_id=?", BigDecimal.class, course, student)).isEqualByComparingTo("0.2");
    assertThat(sourceFunding("ADMIN")).isEqualByComparingTo("0.2");
    transactions.executeWithoutResult(status -> {
      repository.lockCourse(course);
      repository.appendAllocations("PROFESSOR_ASSIGNMENT", List.of(new ar.edu.utn.frc.tup.piv.llm.application.model.NewAllocation(
          course, student, new BigDecimal("0.05"), "reduce free", UUID.randomUUID(), humanActor())));
    });
    assertThat(jdbc.queryForObject("select llm.credit_positions_match(?)", Boolean.class, course)).isTrue();
  }

  private void teacherGrantFixture(UUID teacher) {
    new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource())).executeWithoutResult(status -> {
      UUID command = UUID.randomUUID();
      UUID lot = UUID.randomUUID();
      jdbc.update("insert into llm.credit_commands"
          + "(id,course_cohort_id,organization_id,operation,caller_service,actor_user_id,idempotency_key,fingerprint,request_id,traceparent,result)"
          + " values (?,?,?,'fixture.allocate','test',?,?,'fixture','request','trace','{}')", command, course, organization, actor, command);
      jdbc.update("insert into llm.credit_lots(id,course_cohort_id,source_id,parent_id,student_id,acquisition,fifo_at)"
          + " select ?,course_cohort_id,source_id,id,?,'FREE',fifo_at from llm.credit_lots"
          + " where source_id=? and student_id is null and cap_id is null", lot, student, teacher);
      jdbc.update("insert into llm.credit_postings(command_id,course_cohort_id,lot_id,dimension,delta_usd,reference_type,reference_id)"
          + " values (?,?,?,'ALLOCATION',0.05,'fixture.allocate',?)", command, course, lot, student);
      allocation("0.15");
    });
  }

  @Test
  void grantCannotReuseAnUncoveredLotWhenItsSourceAlreadyAssignedAllBacking() {
    budget(2, "0.15");
    enroll();
    managedFixture();
    var repository = new ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseBudgetRepository(jdbc);
    var transactions = new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
    transactions.executeWithoutResult(status -> {
      repository.lockCourse(course);
      repository.appendAllocations("PROFESSOR_ASSIGNMENT", List.of(new ar.edu.utn.frc.tup.piv.llm.application.model.NewAllocation(
          course, student, new BigDecimal("0.15"), "funded grant", UUID.randomUUID(), humanActor())));
    });
    var ledger = new JdbcEconomicLedgerAdapter(jdbc, new DataSourceTransactionManager(jdbc.getDataSource()));
    ledger.open(new EconomicLedgerPort.AccountOpening(new EconomicAccount(EconomicAccount.Kind.STUDENT, course, student),
        Instant.EPOCH, new BigDecimal("0.12"), "consolidated historical debit"));
    assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
      repository.lockCourse(course);
      repository.appendAllocations("PROFESSOR_ASSIGNMENT", List.of(new ar.edu.utn.frc.tup.piv.llm.application.model.NewAllocation(
          course, student, new BigDecimal("0.17"), "unfunded increase", UUID.randomUUID(), humanActor())));
    })).isInstanceOf(RuntimeException.class);
    assertThat(studentSum("allocated_usd")).isEqualByComparingTo("0.15");
    assertThat(jdbc.queryForObject("select llm.credit_positions_match(?)", Boolean.class, course)).isTrue();
  }

  @Test
  void positiveAdjustmentBeyondAllBackingKeepsSignedDeficitWhenAnotherSourceAppears() {
    enroll();
    managedFixture();
    var manager = new DataSourceTransactionManager(jdbc.getDataSource());
    var repository = new ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseBudgetRepository(jdbc);
    new TransactionTemplate(manager).executeWithoutResult(status -> {
      repository.lockCourse(course);
      repository.appendAllocations("PROFESSOR_ASSIGNMENT", List.of(new ar.edu.utn.frc.tup.piv.llm.application.model.NewAllocation(
          course, UUID.randomUUID(), new BigDecimal("0.90"), "all backing assigned", UUID.randomUUID(), humanActor())));
    });
    var ledger = new JdbcEconomicLedgerAdapter(jdbc, manager,
        new ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository(jdbc));
    ledger.open(new EconomicLedgerPort.AccountOpening(new EconomicAccount(EconomicAccount.Kind.STUDENT, course, student),
        Instant.EPOCH, BigDecimal.ZERO, "opening"));
    var admitted = ledger.begin(costRequest("0.10"));
    var physical = costAttempt();
    ledger.authorize(admitted.claim(), physical, new BigDecimal("0.10"));
    ledger.record(physical.attempt().id(), costEvidence(100, TokenUsage.Quality.ESTIMATED));
    ledger.finish(admitted.claim());
    ledger.record(physical.attempt().id(), costEvidence(150, TokenUsage.Quality.REPORTED));
    assertThat(ledger.coursePool(course).availableUsd()).isEqualByComparingTo("-0.05");
    assertThat(sourceFunding("LEGACY_UNKNOWN")).isEqualByComparingTo("1.00");
    funding().configureLimit(new FundingRequestPort.LimitChange(context(), "COHORT", course, BigDecimal.ONE, 0));
    UUID teacher = funding().request(request(credential(), "0.10", context()));
    approvedFundingFixture(teacher);
    var pool = ledger.coursePool(course);
    assertThat(pool.availableUsd()).isEqualByComparingTo("0.05");
    assertThat(pool.distributableUsd()).isEqualByComparingTo("0.05");
    var recipient = new EconomicAccount(EconomicAccount.Kind.STUDENT, course, UUID.randomUUID());
    var caller = new ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity("test-service", actor, "signed-deficit", "trace");
    assertThatThrownBy(() -> ledger.topUp(new ar.edu.utn.frc.tup.piv.llm.application.port.out.IndividualBudgetPort.TopUp(
        recipient, new BigDecimal("0.06"), "cannot hide negative source", UUID.randomUUID(), caller, false)))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.consumption.BudgetExceededException.class);
    ledger.topUp(new ar.edu.utn.frc.tup.piv.llm.application.port.out.IndividualBudgetPort.TopUp(
        recipient, new BigDecimal("0.05"), "only net capacity", UUID.randomUUID(), caller, false));
    assertThat(ledger.coursePool(course).availableUsd()).isZero();
    assertThat(studentSum("consumed_usd")).isEqualByComparingTo("0.15");
    assertThat(jdbc.queryForObject("select llm.credit_positions_match(?) and llm.credit_facts_match(?)", Boolean.class, course, course)).isTrue();
  }

  @Test
  void institutionalWithdrawalCannotRetireBackingForRestoredRightsAndAnotherConsumption() {
    enroll();
    managedFixture();
    var manager = new DataSourceTransactionManager(jdbc.getDataSource());
    var repository = new ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseBudgetRepository(jdbc);
    new TransactionTemplate(manager).executeWithoutResult(status -> {
      repository.lockCourse(course);
      repository.appendAllocations("PROFESSOR_ASSIGNMENT", List.of(new ar.edu.utn.frc.tup.piv.llm.application.model.NewAllocation(
          course, UUID.randomUUID(), new BigDecimal("0.90"), "other allocation", UUID.randomUUID(), humanActor())));
    });
    var administration = new JdbcFundingAdministration(jdbc, manager, repository, new ObjectMapper());
    administration.fixContribution(new FundingAdministrationPort.Contribution(context(), new BigDecimal("1.20"), 1));
    UUID cap = market().configureCap(new MarketCapacityPort.Cap(context(), "admin-funded-refund", "DIRECT_PURCHASE", new BigDecimal("0.05"), 0));
    var purchase = order(cap, "admin-refunded-right", "0.05");
    market().reserve(purchase);
    market().deliver(purchase);
    var ledger = new JdbcEconomicLedgerAdapter(jdbc, manager);
    UUID earlier = twoAccruedAttempts(ledger);
    ledger.record(earlier, costEvidence(100, TokenUsage.Quality.REPORTED));
    long commands = count("credit_commands");
    assertThat(ledger.coursePool(course).availableUsd()).isEqualByComparingTo("0.10");
    assertThatThrownBy(() -> administration.fixContribution(new FundingAdministrationPort.Contribution(context(), new BigDecimal("1.05"), 2)))
        .isInstanceOf(RuntimeException.class);
    assertThat(count("credit_commands")).isEqualTo(commands);
    assertThat(sourceFunding("ADMIN")).isEqualByComparingTo("0.20");
    administration.fixContribution(new FundingAdministrationPort.Contribution(context(), new BigDecimal("1.10"), 2));
    assertThat(sourceFunding("ADMIN")).isEqualByComparingTo("0.10");
    assertThat(ledger.coursePool(course).availableUsd()).isZero();
    assertThat(purchasedFree()).isEqualByComparingTo("0.05");
    assertThat(studentSum("consumed_usd")).isEqualByComparingTo("0.15");
    assertThat(jdbc.queryForObject("select llm.credit_positions_match(?) and llm.credit_facts_match(?)", Boolean.class, course, course)).isTrue();
  }

  @Test
  void refundedPurchasedRightsRetainProtectionAndKeepOtherConsumptionCommitted() {
    refundPurchasedRightsWithAnotherConsumption(false);
  }

  @Test
  void frozenRefundedPurchasedRightsRemainProtectedButDoNotHideSourceExposure() {
    refundPurchasedRightsWithAnotherConsumption(true);
  }

  private void refundPurchasedRightsWithAnotherConsumption(boolean frozen) {
    enroll();
    managedFixture();
    var manager = new DataSourceTransactionManager(jdbc.getDataSource());
    var repository = new ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseBudgetRepository(jdbc);
    new TransactionTemplate(manager).executeWithoutResult(status -> {
      repository.lockCourse(course);
      repository.appendAllocations("PROFESSOR_ASSIGNMENT", List.of(new ar.edu.utn.frc.tup.piv.llm.application.model.NewAllocation(
          course, UUID.randomUUID(), new BigDecimal("0.90"), "other allocation", UUID.randomUUID(), humanActor())));
    });
    funding().configureLimit(new FundingRequestPort.LimitChange(context(), "COHORT", course, BigDecimal.ONE, 0));
    UUID teacher = funding().request(request(credential(), "0.20", context()));
    approvedFundingFixture(teacher);
    UUID cap = market().configureCap(new MarketCapacityPort.Cap(context(), "teacher-funded-rights", "DIRECT_PURCHASE", new BigDecimal("0.05"), 0));
    var purchase = order(cap, "refundable-right", "0.05");
    market().reserve(purchase);
    market().deliver(purchase);
    var ledger = new JdbcEconomicLedgerAdapter(jdbc, manager);
    UUID earlier = twoAccruedAttempts(ledger);
    if (frozen) {
      new JdbcFundingBacking(jdbc, manager, new ProviderCredentialRepository(jdbc, new ObjectMapper()), new ObjectMapper())
          .change(new FundingBackingPort.Change(context(), teacher, "FROZEN", null, 2, 2));
    }
    ledger.record(earlier, costEvidence(100, TokenUsage.Quality.REPORTED));
    assertThat(studentSum("consumed_usd")).isEqualByComparingTo("0.15");
    assertThat(studentSum("allocated_usd")).isEqualByComparingTo("0.15");
    assertThat(purchasedFree()).isEqualByComparingTo("0.05");
    assertThat(jdbc.queryForObject("select student_excess_usd from llm.credit_source_positions where source_id=?",
        BigDecimal.class, teacher)).isEqualByComparingTo("0.05");
    assertThat(ledger.coursePool(course).availableUsd()).isEqualByComparingTo("0.10");
    if (!frozen) {
      UUID nextCap = market().configureCap(new MarketCapacityPort.Cap(context(), "cover-restored-obligation", "DIRECT_PURCHASE",
          new BigDecimal("0.05"), 0));
      var nextPurchase = order(nextCap, "pay-existing-consumption-preserve-restored-right", "0.05");
      market().reserve(nextPurchase);
      market().deliver(nextPurchase);
      assertThat(purchasedFree()).isEqualByComparingTo("0.05");
      assertThat(studentSum("allocated_usd")).isEqualByComparingTo("0.20");
      assertThat(studentSum("consumed_usd")).isEqualByComparingTo("0.15");
      assertThat(jdbc.queryForObject("select student_excess_usd from llm.credit_source_positions where source_id=?",
          BigDecimal.class, teacher)).isZero();
    }
    assertThat(jdbc.queryForObject("select llm.credit_positions_match(?) and llm.credit_facts_match(?)", Boolean.class, course, course)).isTrue();
  }

  private UUID twoAccruedAttempts(JdbcEconomicLedgerAdapter ledger) {
    ledger.open(new EconomicLedgerPort.AccountOpening(new EconomicAccount(EconomicAccount.Kind.STUDENT, course, student),
        Instant.EPOCH, BigDecimal.ZERO, "opening"));
    var first = ledger.begin(costRequest("0.10"));
    var second = ledger.begin(costRequest("0.05"));
    var earlier = costAttempt();
    var later = costAttempt();
    ledger.authorize(first.claim(), earlier, new BigDecimal("0.10"));
    ledger.authorize(second.claim(), later, new BigDecimal("0.05"));
    ledger.record(earlier.attempt().id(), costEvidence(150, TokenUsage.Quality.ESTIMATED));
    ledger.record(later.attempt().id(), costEvidence(50, TokenUsage.Quality.ESTIMATED));
    ledger.finish(first.claim());
    ledger.finish(second.claim());
    return earlier.attempt().id();
  }

  @Test
  void individualAndBulkRechargeFormalizeAlreadyCommittedSourceDebtWithoutNeedingFreeCapacityAgain() {
    enroll();
    managedFixture();
    var mapper = new ObjectMapper().findAndRegisterModules();
    var manager = new DataSourceTransactionManager(jdbc.getDataSource());
    var ledger = new JdbcEconomicLedgerAdapter(jdbc, manager,
        new ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository(jdbc),
        new ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.IdempotencyRepository(jdbc, mapper), mapper);
    var account = new EconomicAccount(EconomicAccount.Kind.STUDENT, course, student);
    ledger.open(new EconomicLedgerPort.AccountOpening(account, Instant.EPOCH, new BigDecimal("0.12"), "backed-obligation"));
    funding().configureLimit(new FundingRequestPort.LimitChange(context(), "COHORT", course, BigDecimal.ONE, 0));
    UUID teacher = funding().request(request(credential(), "0.10", context()));
    approvedFundingFixture(teacher);
    teacherGrantFixture(teacher);
    new JdbcFundingBacking(jdbc, manager, new ProviderCredentialRepository(jdbc, mapper), mapper)
        .change(new FundingBackingPort.Change(context(), teacher, "FROZEN", null, 2, 2));
    market().configureCap(new MarketCapacityPort.Cap(context(), "all-free-admin", "DIRECT_PURCHASE", new BigDecimal("0.88"), 0));
    assertThat(ledger.balance(account).availableUsd()).isEqualByComparingTo("0.03");
    var pool = ledger.coursePool(course);
    assertThat(pool.availableUsd()).isEqualByComparingTo("0.05");
    assertThat(pool.distributableUsd()).isZero();
    assertThat(ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget.CreditCoursePoolResponse.from(course, pool, true).distributableCredits())
        .isEqualTo("0");
    var caller = new ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity("test-service", actor, "debt-recharge", "trace");
    var single = new ar.edu.utn.frc.tup.piv.llm.application.port.out.IndividualBudgetPort.TopUp(
        account, new BigDecimal("0.01"), "source obligation", UUID.randomUUID(), caller, false);
    var result = ledger.topUp(single);
    assertThat(ledger.topUp(single)).isEqualTo(result);
    var bulk = new ar.edu.utn.frc.tup.piv.llm.application.port.out.IndividualBudgetPort.BulkTopUp(
        course, List.of(student), new BigDecimal("0.01"), "remaining source obligation", UUID.randomUUID(), caller, false);
    var batch = ledger.topUpBulk(bulk);
    assertThat(ledger.topUpBulk(bulk)).isEqualTo(batch);
    assertThat(studentSum("allocated_usd")).isEqualByComparingTo("0.17");
    assertThat(studentSum("consumed_usd")).isEqualByComparingTo("0.12");
    assertThat(sourceFunding("LEGACY_UNKNOWN")).isEqualByComparingTo("1.00");
    assertThat(sourceFunding("TEACHER")).isEqualByComparingTo("0.10");
    assertThatThrownBy(() -> ledger.topUp(new ar.edu.utn.frc.tup.piv.llm.application.port.out.IndividualBudgetPort.TopUp(
        account, new BigDecimal("0.01"), "cannot spend cap", UUID.randomUUID(), caller, false)))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.consumption.BudgetExceededException.class);
    assertThat(jdbc.queryForObject("select llm.credit_positions_match(?) and llm.credit_facts_match(?)", Boolean.class, course, course)).isTrue();
  }

  @Test
  void cutoverKeepsPreviouslyExposedFixedAndProviderOperationsAndTheirReplays() {
    var ledger = new JdbcEconomicLedgerAdapter(jdbc, new DataSourceTransactionManager(jdbc.getDataSource()));
    var account = new EconomicAccount(EconomicAccount.Kind.STUDENT, course, student);
    ledger.open(new EconomicLedgerPort.AccountOpening(account, Instant.EPOCH, new BigDecimal("0.02"), "pre-cut-opening"));
    var fixed = ledger.reserve(operation(account, new BigDecimal("0.05")), Duration.ofMinutes(1));
    var fixedAttempt = new EconomicLedgerPort.Attempt(UUID.randomUUID(), 1, new EconomicLedgerPort.Target("fake", "fake", null), null);
    ledger.authorize(fixed.claim(), fixedAttempt);
    var provider = ledger.begin(costRequest("0.03"));
    var providerAttempt = costAttempt();
    ledger.authorize(provider.claim(), providerAttempt, new BigDecimal("0.02"));
    enroll();
    assertThat(studentSum("consumed_usd")).isEqualByComparingTo("0.02");
    assertThat(studentSum("reserved_usd")).isEqualByComparingTo("0.08");
    managedFixture();
    for (int replay = 0; replay < 2; replay++) {
      ledger.record(fixedAttempt.id(), new PhysicalEvidence(PhysicalEvidence.Outcome.VALID, TokenUsage.unknown(), 10));
      ledger.confirm(fixed.claim(), fixedAttempt.id());
      ledger.record(providerAttempt.attempt().id(), costEvidence(20, TokenUsage.Quality.REPORTED));
      ledger.finish(provider.claim());
    }
    assertThat(studentSum("consumed_usd")).isEqualByComparingTo("0.09");
    assertThat(studentSum("reserved_usd")).isZero();
    assertThat(sourceFunding("LEGACY_UNKNOWN")).isEqualByComparingTo("1.00");
    assertThat(jdbc.queryForObject("select attribution_ready from llm.credit_economy_cohorts where course_cohort_id=?",
        Boolean.class, course)).isTrue();
    assertThat(jdbc.queryForObject("select llm.credit_positions_match(?) and llm.credit_facts_match(?)", Boolean.class, course, course)).isTrue();
  }

  @Test
  void lateRefundCannotMakeAPurchaseCoverDebtAlreadyBackedByAnotherLotOfTheSameSource() {
    enroll();
    managedFixture();
    var manager = new DataSourceTransactionManager(jdbc.getDataSource());
    funding().configureLimit(new FundingRequestPort.LimitChange(context(), "COHORT", course, BigDecimal.ONE, 0));
    UUID teacher = funding().request(request(credential(), "0.10", context()));
    approvedFundingFixture(teacher);
    teacherGrantFixture(teacher);
    new JdbcFundingBacking(jdbc, manager, new ProviderCredentialRepository(jdbc, new ObjectMapper()), new ObjectMapper())
        .change(new FundingBackingPort.Change(context(), teacher, "FROZEN", null, 2, 2));
    var ledger = new JdbcEconomicLedgerAdapter(jdbc, manager);
    ledger.open(new EconomicLedgerPort.AccountOpening(new EconomicAccount(EconomicAccount.Kind.STUDENT, course, student),
        Instant.EPOCH, BigDecimal.ZERO, "opening"));
    var first = ledger.begin(costRequest("0.08"));
    var earlier = costAttempt();
    ledger.authorize(first.claim(), earlier, new BigDecimal("0.08"));
    ledger.record(earlier.attempt().id(), costEvidence(80, TokenUsage.Quality.ESTIMATED));
    ledger.finish(first.claim());
    var second = ledger.begin(costRequest("0.02"));
    var later = costAttempt();
    ledger.authorize(second.claim(), later, new BigDecimal("0.02"));
    ledger.record(later.attempt().id(), costEvidence(120, TokenUsage.Quality.ESTIMATED));
    ledger.finish(second.claim());
    ledger.record(earlier.attempt().id(), costEvidence(0, TokenUsage.Quality.REPORTED));
    assertThat(studentSum("consumed_usd")).isEqualByComparingTo("0.12");
    var account = new EconomicAccount(EconomicAccount.Kind.STUDENT, course, student);
    assertThat(ledger.balance(account).availableUsd()).isEqualByComparingTo("0.03");
    assertThat(new JdbcCreditEconomyQueries(jdbc, manager).student(context().checkpoint().scope(), student).balance().usable()).isEqualTo("0.000");
    assertThatThrownBy(() -> ledger.begin(costRequest("0.01")))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure.class);
    UUID cap = market().configureCap(new MarketCapacityPort.Cap(context(), "real-source-debt", "DIRECT_PURCHASE", new BigDecimal("0.05"), 0));
    var purchase = order(cap, "only-uncovered-source-obligations", "0.05");
    market().reserve(purchase);
    market().deliver(purchase);
    assertThat(purchasedFree()).isEqualByComparingTo("0.03");
    assertThat(studentSum("allocated_usd")).isEqualByComparingTo("0.20");
    assertThat(studentSum("consumed_usd")).isEqualByComparingTo("0.12");
    assertThat(jdbc.queryForObject("select llm.credit_positions_match(?) and llm.credit_facts_match(?)", Boolean.class, course, course)).isTrue();
  }

  @Test
  void freezeAndReservationSerializeAcrossIndependentConnectionsWithoutLosingHeldCapacity() throws Exception {
    enroll();
    managedFixture();
    funding().configureLimit(new FundingRequestPort.LimitChange(context(), "COHORT", course, BigDecimal.ONE, 0));
    UUID teacher = funding().request(request(credential(), "0.10", context()));
    approvedFundingFixture(teacher);
    teacherGrantFixture(teacher);
    var ledger = new JdbcEconomicLedgerAdapter(jdbc, new DataSourceTransactionManager(jdbc.getDataSource()));
    var account = new EconomicAccount(EconomicAccount.Kind.STUDENT, course, student);
    ledger.open(new EconomicLedgerPort.AccountOpening(account, Instant.EPOCH, new BigDecimal("0.10"), "spent-admin"));
    var ready = new java.util.concurrent.CountDownLatch(2);
    var start = new java.util.concurrent.CountDownLatch(1);
    var other = new JdbcTemplate(new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
    var backing = new JdbcFundingBacking(other, new DataSourceTransactionManager(other.getDataSource()),
        new ProviderCredentialRepository(other, new ObjectMapper()), new ObjectMapper());
    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      var freeze = executor.submit(() -> {
        ready.countDown();
        assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
        return backing.change(new FundingBackingPort.Change(context(), teacher, "FROZEN", null, 2, 2));
      });
      var reserve = executor.submit(() -> {
        ready.countDown();
        assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
        try {
          return ledger.reserve(operation(account, new BigDecimal("0.04")), Duration.ofMinutes(1));
        } catch (ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure rejected) {
          assertThat(rejected.reason()).isEqualTo(ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure.Reason.INSUFFICIENT_BALANCE);
          return null;
        }
      });
      try {
        assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
      } finally {
        start.countDown();
      }
      freeze.get(10, TimeUnit.SECONDS);
      var held = reserve.get(10, TimeUnit.SECONDS);
      if (held != null) {
        assertThat(sourcePosting("TEACHER", "RESERVATION")).isEqualByComparingTo("0.04");
        ledger.release(held.claim());
      }
    }
    assertThat(sourcePosting("TEACHER", "RESERVATION")).isZero();
    assertThat(sourcePosting("TEACHER", "CONSUMPTION")).isZero();
    assertThatThrownBy(() -> ledger.reserve(operation(account, new BigDecimal("0.01")), Duration.ofMinutes(1)))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure.class);
    assertThat(jdbc.queryForObject("select llm.credit_positions_match(?) and llm.credit_facts_match(?)", Boolean.class, course, course)).isTrue();
  }

  @Test
  void journalWriteFailureRollsBackCanonicalReservationAndAllItsCommands() {
    enroll();
    managedFixture();
    var manager = new DataSourceTransactionManager(jdbc.getDataSource());
    var account = new EconomicAccount(EconomicAccount.Kind.STUDENT, course, student);
    new JdbcEconomicLedgerAdapter(jdbc, manager).open(new EconomicLedgerPort.AccountOpening(account, Instant.EPOCH, BigDecimal.ZERO, "opening"));
    long before = count("credit_commands");
    var failed = org.mockito.Mockito.spy(jdbc);
    org.mockito.Mockito.doAnswer(call -> {
      call.callRealMethod();
      throw new org.springframework.dao.DataAccessResourceFailureException("synthetic-journal-write-failure");
    }).when(failed).update(org.mockito.ArgumentMatchers.startsWith("insert into llm.credit_postings"), org.mockito.ArgumentMatchers.any(Object[].class));
    var ledger = new JdbcEconomicLedgerAdapter(failed, manager);
    assertThatThrownBy(() -> ledger.reserve(operation(account), Duration.ofMinutes(1)))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure.class);
    org.mockito.Mockito.verify(failed).update(org.mockito.ArgumentMatchers.startsWith("insert into llm.credit_postings"),
        org.mockito.ArgumentMatchers.any(Object[].class));
    assertThat(count("credit_commands")).isEqualTo(before);
    assertThat(jdbc.queryForObject("select count(*) from llm.gateway_economic_operations where account_id=?", Integer.class, account.id())).isZero();
    assertThat(studentSum("reserved_usd")).isZero();
    assertThat(jdbc.queryForObject("select llm.credit_positions_match(?) and llm.credit_facts_match(?)", Boolean.class, course, course)).isTrue();
  }

  @Test
  void managedLegacyHttpWritersKeepUsdCreditsBulkAndReplayOnTheSameJournal() throws Exception {
    enroll();
    managedFixture();
    var mvc = legacyBudgetHttp();
    String path = "/api/llm/courses/" + course + "/ai-budget/students/";
    UUID other = UUID.randomUUID();
    var recipients = List.of(student.toString(), other.toString());
    var mapper = new ObjectMapper();
    var commands = List.of(
        org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/llm/admin/courses/" + course + "/ai-budget")
            .content("{\"total_usd\":\"1.2000\",\"reason\":\"legacy absolute\"}"),
        org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(path + student)
            .content("{\"allocated_usd\":\"0.15\"}"),
        org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(path + student + "/credit-allocation")
            .content("{\"credits\":\"20000\"}"),
        org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path + "bulk")
            .content(mapper.writeValueAsString(Map.of("student_ids", recipients, "allocated_usd", "0.25"))),
        org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path + "bulk/credit-allocation")
            .content(mapper.writeValueAsString(Map.of("student_ids", recipients, "credits", "30000"))),
        org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path + student + "/top-ups")
            .content("{\"amount_usd\":\"0.01\",\"reason\":\"USD increment\"}"),
        org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path + student + "/top-ups/credits")
            .content("{\"credits\":\"1000\",\"reason\":\"Credits increment\"}"),
        org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path + "bulk/top-ups/credits")
            .content(mapper.writeValueAsString(Map.of("student_ids", recipients, "credits", "1000", "reason", "bulk increment"))));
    for (var command : commands) {
      command.contentType(org.springframework.http.MediaType.APPLICATION_JSON).header("Idempotency-Key", UUID.randomUUID());
      var first = mvc.perform(command).andReturn().getResponse();
      assertThat(first.getStatus()).as(first.getContentAsString()).isEqualTo(200);
      var replay = mvc.perform(command).andReturn().getResponse();
      assertThat(replay.getStatus()).as(replay.getContentAsString()).isEqualTo(200);
      assertThat(mapper.readTree(replay.getContentAsString())).isEqualTo(mapper.readTree(first.getContentAsString()));
      assertThat(jdbc.queryForObject("select llm.credit_positions_match(?) and llm.credit_facts_match(?)", Boolean.class, course, course)).isTrue();
    }
    assertThat(studentSum("allocated_usd")).isEqualByComparingTo("0.33");
    assertThat(sourceFunding("LEGACY_UNKNOWN")).isEqualByComparingTo("1.00");
    assertThat(sourceFunding("ADMIN")).isEqualByComparingTo("0.20");
    UUID cap = market().configureCap(new MarketCapacityPort.Cap(context(), "protected-legacy-api", "DIRECT_PURCHASE", new BigDecimal("0.05"), 0));
    var purchase = order(cap, "legacy-reduction-order", "0.05");
    market().reserve(purchase);
    market().deliver(purchase);
    long before = count("student_ai_allocation");
    var rejected = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(path + student + "/credit-allocation")
        .header("Idempotency-Key", UUID.randomUUID()).contentType(org.springframework.http.MediaType.APPLICATION_JSON)
        .content("{\"credits\":\"4000\"}")).andReturn().getResponse();
    assertThat(rejected.getStatus()).as(rejected.getContentAsString()).isEqualTo(422);
    assertThat(count("student_ai_allocation")).isEqualTo(before);
    assertThat(purchasedFree()).isEqualByComparingTo("0.05");
  }

  private org.springframework.test.web.servlet.MockMvc legacyBudgetHttp() {
    // Authentication grants are tested in the security vertical; this fixture exercises real financial writers after authorization.
    var mapper = new ObjectMapper().findAndRegisterModules();
    var manager = new DataSourceTransactionManager(jdbc.getDataSource());
    var audit = new ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository(jdbc);
    var idempotency = new ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.IdempotencyRepository(jdbc, mapper);
    var caller = new ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity("test-service", actor, "legacy-writers",
        "00-11111111111111111111111111111111-1111111111111111-01");
    ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort memberships = (cohort, user, identity) ->
        new ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort.Membership("STUDENT", "ACTIVE", true, false);
    var floors = new ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.LogicalBalanceGuard(
        new ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.JdbcLogicalBalanceFloorAdapter(jdbc),
        new ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.GatewayEconomicSettings(false, false, "", false));
    var service = new ar.edu.utn.frc.tup.piv.llm.application.service.CourseBudgetService(
        new ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseBudgetRepository(jdbc),
        new ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AiConsumptionRepository(jdbc,
            new ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext()), memberships,
        new ar.edu.utn.frc.tup.piv.llm.application.service.AllocationBookkeeping(idempotency, audit, mapper, new TransactionTemplate(manager)), floors);
    var authorization = org.mockito.Mockito.mock(ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization.class);
    org.mockito.Mockito.when(authorization.requirePermittedUserOrService()).thenReturn(caller);
    org.mockito.Mockito.when(authorization.requirePermittedConsumptionActor()).thenReturn(caller);
    var courses = org.mockito.Mockito.mock(ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization.class);
    var learners = org.mockito.Mockito.mock(ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.TutorGatewayAuthorization.class);
    var administration = org.mockito.Mockito.mock(ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.OrganizationAdministration.class);
    org.mockito.Mockito.when(administration.holds()).thenReturn(true);
    var ledger = new JdbcEconomicLedgerAdapter(jdbc, manager, audit, idempotency, mapper);
    var individual = new ar.edu.utn.frc.tup.piv.llm.application.service.IndividualBudgetService(ledger, memberships,
        new ar.edu.utn.frc.tup.piv.llm.configuration.IndividualBudgetSettings(null, null, null, null, null), audit);
    return org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(
        new ar.edu.utn.frc.tup.piv.llm.adapter.in.web.CourseBudgetController(service, authorization, learners, courses),
        new ar.edu.utn.frc.tup.piv.llm.adapter.in.web.IndividualBudgetController(individual, authorization, courses, learners,
            administration, new ar.edu.utn.frc.tup.piv.llm.application.service.ExposureResolutionService(ledger,
                new ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext())))
        .setControllerAdvice(new ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ApiExceptionHandler(),
            new ar.edu.utn.frc.tup.piv.llm.adapter.in.web.AiConsumptionExceptionHandler()).build();
  }

  @Test
  void initialGrantWaitsForUsablePoolInsteadOfReusingMarketCap() {
    enroll();
    managedFixture();
    var ledger = new JdbcEconomicLedgerAdapter(jdbc, new DataSourceTransactionManager(jdbc.getDataSource()),
        new ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository(jdbc));
    UUID cap = market().configureCap(new MarketCapacityPort.Cap(context(), "initial-grant-cap", "DIRECT_PURCHASE", new BigDecimal("0.90"), 0));
    var newcomer = new EconomicAccount(EconomicAccount.Kind.STUDENT, course, UUID.randomUUID());
    var opening = new EconomicLedgerPort.AccountOpening(newcomer, Instant.EPOCH, BigDecimal.ZERO, "initial-test");
    var caller = new ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity("test-service", actor, "initial-request", "initial-trace");
    assertThat(ledger.initialize(opening, new BigDecimal("0.01"), caller).status()).isEqualTo("PENDING_POOL");
    assertThat(ledger.balance(newcomer).allocatedUsd()).isZero();
    market().configureCap(new MarketCapacityPort.Cap(context(), "initial-grant-cap", "DIRECT_PURCHASE", new BigDecimal("0.85"), 1));
    var granted = ledger.initialize(opening, new BigDecimal("0.01"), caller);
    assertThat(granted.status()).isEqualTo("READY");
    assertThat(ledger.initialize(opening, new BigDecimal("0.01"), caller)).isEqualTo(granted);
    assertThat(ledger.balance(newcomer).allocatedUsd()).isEqualByComparingTo("0.01");
    assertThat(jdbc.queryForObject("select llm.credit_positions_match(?) and llm.credit_facts_match(?)", Boolean.class, course, course)).isTrue();
  }

  @Test
  void purchasedCoverageOfEarlierRequestReturnsAsProtectedWhenEnvelopeIsReleased() {
    enroll();
    managedFixture();
    var ledger = new JdbcEconomicLedgerAdapter(jdbc, new DataSourceTransactionManager(jdbc.getDataSource()));
    var pending = pendingRequestWithPurchasedCoverage(ledger);
    assertThat(purchasedFree()).isEqualByComparingTo("0.02");
    ledger.finish(pending);
    ledger.finish(pending);
    assertThat(purchasedFree()).isEqualByComparingTo("0.05");
    assertThat(studentSum("reserved_usd")).isZero();
    assertThat(studentSum("consumed_usd")).isEqualByComparingTo("0.08");
    assertThat(jdbc.queryForObject("select llm.credit_positions_match(?) and llm.credit_facts_match(?)", Boolean.class, course, course)).isTrue();
  }

  @Test
  void purchasedRequestCoverageTransfersToAttemptAndNegativeAdjustmentRestoresItsRights() {
    enroll();
    managedFixture();
    var ledger = new JdbcEconomicLedgerAdapter(jdbc, new DataSourceTransactionManager(jdbc.getDataSource()));
    var pending = pendingRequestWithPurchasedCoverage(ledger);
    var physical = costAttempt();
    assertThat(ledger.authorize(pending, physical, new BigDecimal("0.05"))).isTrue();
    assertThat(studentSum("reserved_usd")).isEqualByComparingTo("0.05");
    ledger.record(physical.attempt().id(), costEvidence(40, TokenUsage.Quality.ESTIMATED));
    ledger.finish(pending);
    assertThat(purchasedFree()).isEqualByComparingTo("0.03");
    assertThat(studentSum("consumed_usd")).isEqualByComparingTo("0.12");
    ledger.record(physical.attempt().id(), costEvidence(10, TokenUsage.Quality.REPORTED));
    ledger.record(physical.attempt().id(), costEvidence(10, TokenUsage.Quality.REPORTED));
    assertThat(purchasedFree()).isEqualByComparingTo("0.05");
    assertThat(studentSum("consumed_usd")).isEqualByComparingTo("0.09");
    assertThat(studentSum("reserved_usd")).isZero();
    assertThat(jdbc.queryForObject("select llm.credit_positions_match(?) and llm.credit_facts_match(?)", Boolean.class, course, course)).isTrue();
  }

  private ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCostLedgerPort.Claim pendingRequestWithPurchasedCoverage(
      JdbcEconomicLedgerAdapter ledger) {
    var account = new EconomicAccount(EconomicAccount.Kind.STUDENT, course, student);
    ledger.open(new EconomicLedgerPort.AccountOpening(account, Instant.EPOCH, BigDecimal.ZERO, "opening"));
    var admitted = ledger.begin(costRequest("0.10"));
    var physical = costAttempt();
    ledger.authorize(admitted.claim(), physical, new BigDecimal("0.05"));
    ledger.record(physical.attempt().id(), costEvidence(80, TokenUsage.Quality.ESTIMATED));
    assertThat(studentSum("reserved_usd")).isEqualByComparingTo("0.05");
    var market = market();
    UUID cap = market.configureCap(new MarketCapacityPort.Cap(context(), "cover-reserve", "DIRECT_PURCHASE", new BigDecimal("0.05"), 0));
    var purchase = order(cap, "cover-reserve-order", "0.05");
    market.reserve(purchase);
    market.deliver(purchase);
    assertThat(studentSum("allocated_usd")).isEqualByComparingTo("0.15");
    assertThat(studentSum("consumed_usd")).isEqualByComparingTo("0.08");
    return admitted.claim();
  }

  private ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCostLedgerPort.Request costRequest(String maximum) {
    return new ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCostLedgerPort.Request(
        new EconomicAccount(EconomicAccount.Kind.STUDENT, course, student),
        new LogicalOperation.Key("test-service", "cost", UUID.randomUUID(), "a".repeat(64)),
        new AiCallAttribution(AiCallDomain.TUTOR, course, student),
        new ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCostLedgerPort.RequestTerms(
            new BigDecimal(maximum), BigDecimal.ZERO, Instant.now().plusSeconds(60)),
        new LogicalOperation.Trace("coverage", "00-11111111111111111111111111111111-1111111111111111-01"));
  }

  private ar.edu.utn.frc.tup.piv.llm.application.port.out.PhysicalAttemptPort.Request costAttempt() {
    return new ar.edu.utn.frc.tup.piv.llm.application.port.out.PhysicalAttemptPort.Request(
        new ar.edu.utn.frc.tup.piv.llm.application.port.out.PhysicalAttemptPort.Operation(UUID.randomUUID(), ModelFunction.TUTOR,
            new AiCallAttribution(AiCallDomain.TUTOR, course, student),
            new LogicalOperation.Trace("coverage-attempt", "00-11111111111111111111111111111111-1111111111111111-01")),
        new EconomicLedgerPort.Attempt(UUID.randomUUID(), 1, new EconomicLedgerPort.Target("fake", "fake", UUID.randomUUID()),
            new ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PriceSnapshot(BigDecimal.ONE, new BigDecimal("2"), "test-price", Instant.EPOCH)),
        Instant.now().plusSeconds(30));
  }

  private static PhysicalEvidence costEvidence(int input, TokenUsage.Quality quality) {
    return new PhysicalEvidence(PhysicalEvidence.Outcome.VALID, new TokenUsage(input, 0, quality), 10);
  }

  @Test
  void courseBalanceAndAdministrativeFloorIncludeMarketCommitmentExactlyOnce() {
    enroll();
    managedFixture();
    var manager = new DataSourceTransactionManager(jdbc.getDataSource());
    var ledger = new JdbcEconomicLedgerAdapter(jdbc, manager);
    UUID cap = market().configureCap(new MarketCapacityPort.Cap(context(), "course-pool", "DIRECT_PURCHASE", new BigDecimal("0.80"), 0));
    market().reserve(order(cap, "pending-pool-order", "0.05"));
    var courseAccount = new EconomicAccount(EconomicAccount.Kind.COURSE, course, null);
    assertThat(ledger.balance(courseAccount).availableUsd()).isEqualByComparingTo("0.10");
    new TransactionTemplate(manager).executeWithoutResult(status -> {
      var floors = new ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.JdbcLogicalBalanceFloorAdapter(jdbc);
      assertThat(floors.course(course)).isEqualByComparingTo("0.80");
    });
    assertThat(jdbc.queryForObject("select llm.credit_positions_match(?) and llm.credit_facts_match(?)", Boolean.class, course, course)).isTrue();
  }

  @Test
  void internalPurchaseCoversAccruedDebtAndProtectsOnlyUnconsumedRemainder() {
    enroll();
    managedFixture();
    var ledger = new JdbcEconomicLedgerAdapter(jdbc, new DataSourceTransactionManager(jdbc.getDataSource()));
    ledger.open(new EconomicLedgerPort.AccountOpening(new EconomicAccount(EconomicAccount.Kind.STUDENT, course, student),
        Instant.EPOCH, new BigDecimal("0.12"), "prior-accrued-cost"));
    var market = market();
    var capCommand = new MarketCapacityPort.Cap(context(), "direct-offer", "DIRECT_PURCHASE", new BigDecimal("0.20"), 0);
    UUID cap = market.configureCap(capCommand);
    assertThat(market.configureCap(capCommand)).isEqualTo(cap);
    var order = order(cap, "purchase-1", "0.05");
    UUID id = market.reserve(order);
    market.deliver(order);
    market.deliver(order(cap, "purchase-1", "0.05"));
    assertThat(orderState(id)).isEqualTo("DELIVERED");
    assertThat(studentSum("allocated_usd")).isEqualByComparingTo("0.15");
    assertThat(studentSum("consumed_usd")).isEqualByComparingTo("0.12");
    assertThat(purchasedFree()).isEqualByComparingTo("0.03");
    new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource())).executeWithoutResult(status -> {
      var floors = new ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.JdbcLogicalBalanceFloorAdapter(jdbc);
      assertThat(floors.students(course).get(student)).isEqualByComparingTo("0.15");
    });
    assertThat(jdbc.queryForObject("select count(*) from llm.student_ai_allocation where course_cohort_id=?"
        + " and source='MARKET_PURCHASE'", Integer.class, course)).isEqualTo(1);
    var repository = new ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseBudgetRepository(jdbc);
    assertThatThrownBy(() -> new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()))
        .executeWithoutResult(status -> {
          repository.lockCourse(course);
          repository.appendAllocations("PROFESSOR_ASSIGNMENT", List.of(new ar.edu.utn.frc.tup.piv.llm.application.model.NewAllocation(
              course, student, new BigDecimal("0.14"), "cannot confiscate purchased remainder", UUID.randomUUID(), humanActor())));
        })).isInstanceOf(RuntimeException.class);
    assertThat(studentSum("allocated_usd")).isEqualByComparingTo("0.15");
  }

  @Test
  void purchaseSmallerThanDebtIsDeliveredWithoutWaitingForFutureFunding() {
    enroll();
    managedFixture();
    var ledger = new JdbcEconomicLedgerAdapter(jdbc, new DataSourceTransactionManager(jdbc.getDataSource()));
    ledger.open(new EconomicLedgerPort.AccountOpening(new EconomicAccount(EconomicAccount.Kind.STUDENT, course, student),
        Instant.EPOCH, new BigDecimal("0.18"), "prior-accrued-cost"));
    var market = market();
    UUID cap = market.configureCap(new MarketCapacityPort.Cap(context(), "small-offer", "DIRECT_PURCHASE", new BigDecimal("0.05"), 0));
    var order = order(cap, "debt-larger-than-purchase", "0.05");
    UUID id = market.reserve(order);
    market.deliver(order);
    assertThat(orderState(id)).isEqualTo("DELIVERED");
    assertThat(studentSum("allocated_usd").subtract(studentSum("consumed_usd"))).isEqualByComparingTo("-0.03");
    assertThat(purchasedFree()).isZero();
    assertThat(jdbc.queryForObject("select llm.credit_positions_match(?) and llm.credit_facts_match(?)", Boolean.class, course, course)).isTrue();
  }

  @Test
  void internalOrdersCannotOversellResurrectOrChangeBuyerAndCancellationPreservesCap() {
    enroll();
    managedFixture();
    var market = market();
    UUID cap = market.configureCap(new MarketCapacityPort.Cap(context(), "finite-offer", "DIRECT_PURCHASE", new BigDecimal("0.05"), 0));
    var first = order(cap, "first-order", "0.05");
    UUID held = market.reserve(first);
    var second = order(cap, "second-order", "0.05");
    UUID rejected = market.reserve(second);
    assertThat(orderState(rejected)).isEqualTo("REJECTED");
    market.cancel(first);
    assertThat(orderState(held)).isEqualTo("CANCELLED");
    assertThat(market.reserve(order(cap, "second-order", "0.05"))).isEqualTo(rejected);
    assertThatThrownBy(() -> market.deliver(second)).isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> market.reserve(order(cap, "first-order", "0.04"))).isInstanceOf(RuntimeException.class);
    assertThat(studentSum("allocated_usd")).isEqualByComparingTo("0.10");
    assertThat(jdbc.queryForObject("select sum(allocated_usd) from llm.credit_lot_positions where cap_id=?",
        BigDecimal.class, cap)).isEqualByComparingTo("0.05");
  }

  @Test
  void restrictedTeacherSourceLeavesAdminUsableAndRequiresApprovedReactivation() {
    enroll();
    managedFixture();
    var funding = funding();
    funding.configureLimit(new FundingRequestPort.LimitChange(context(), "COHORT", course, BigDecimal.ONE, 0));
    var key = credential();
    UUID source = funding.request(request(key, "0.10", context()));
    approvedFundingFixture(source);
    var backing = new JdbcFundingBacking(jdbc, new DataSourceTransactionManager(jdbc.getDataSource()),
        new ProviderCredentialRepository(jdbc, new ObjectMapper()), new ObjectMapper());
    var freeze = new FundingBackingPort.Change(context(), source, "FROZEN", null, 2, 2);
    UUID command = backing.change(freeze);
    assertThat(backing.change(freeze)).isEqualTo(command);
    assertThat(jdbc.queryForObject("select backing from llm.credit_funding_sources where id=?", String.class, source))
        .isEqualTo("FROZEN");
    var queries = new JdbcCreditEconomyQueries(jdbc, new DataSourceTransactionManager(jdbc.getDataSource()));
    assertThat(queries.course(context().checkpoint().scope()).finances().distributable()).isEqualTo("90000.000");
    assertThat(queries.sources(context().checkpoint().scope())).anyMatch(value -> source.equals(value.id())
        && "BACKING_INVALID".equals(value.reason()));
    var active = new FundingBackingPort.Change(context(), source, "ACTIVE", key.id(), 3, 2);
    backing.change(active);
    assertThat(queries.course(context().checkpoint().scope()).finances().distributable()).isEqualTo("100000.000");
    assertThat(sourceFunding("TEACHER")).isEqualByComparingTo("0.10");
  }

  @Test
  void studentPositionCarriesTheCohortModeAndNeverCrossesTenants() {
    enroll();
    var queries = new JdbcCreditEconomyQueries(jdbc, new DataSourceTransactionManager(jdbc.getDataSource()));
    var scope = context().checkpoint().scope();
    var tracking = queries.student(scope, student);
    assertThat(tracking.mode()).isEqualTo("TRACKING");
    assertThat(tracking.mode()).isEqualTo(queries.course(scope).mode());
    managedFixture();
    var managed = queries.student(scope, student);
    assertThat(managed.mode()).isEqualTo("MANAGED");
    assertThat(managed.mode()).isEqualTo(queries.course(scope).mode());
    // Reading the mode adds no write: the projections stay reconciled.
    assertThat(jdbc.queryForObject("select llm.credit_positions_match(?) and llm.credit_facts_match(?)", Boolean.class,
        course, course)).isTrue();
    var foreign = new CreditProvenancePort.Scope(UUID.randomUUID(), course);
    assertThatThrownBy(() -> queries.student(foreign, student)).isInstanceOf(java.util.NoSuchElementException.class);
  }

  @Test
  void protectedReadModelKeepsAccountingAvailableSeparateFromUsable() {
    enroll();
    managedFixture();
    var market = market();
    UUID cap = market.configureCap(new MarketCapacityPort.Cap(context(), "read-offer", "DIRECT_PURCHASE", new BigDecimal("0.05"), 0));
    var order = order(cap, "read-order", "0.05");
    market.reserve(order);
    market.deliver(order);
    var queries = new JdbcCreditEconomyQueries(jdbc, new DataSourceTransactionManager(jdbc.getDataSource()));
    var before = queries.student(context().checkpoint().scope(), student);
    assertThat(before.acquired().gross()).isEqualTo("5000.000");
    assertThat(before.acquired().free()).isEqualTo("5000.000");
    assertThat(before.balance().available()).isEqualTo("15000.000");
    UUID purchasedSource = jdbc.queryForObject("select source_id from llm.credit_lots where order_id=(select id"
        + " from llm.credit_market_orders where order_reference='read-order')", UUID.class);
    jdbc.update("update llm.credit_funding_sources set backing='FROZEN',restriction_reason='BACKING_INVALID'"
        + " where id=?", purchasedSource);
    var after = queries.student(context().checkpoint().scope(), student);
    assertThat(after.balance().available()).isEqualTo("15000.000");
    assertThat(after.acquired().protectedTotal()).isEqualTo("5000.000");
    assertThat(after.restrictions().purchasedFrozen()).isEqualTo("5000.000");
    assertThat(after.balance().usable()).isEqualTo("0.000");
    assertThat(queries.history(context().checkpoint().scope(), student)).isNotEmpty();
  }

  @Test
  void authorizedInstitutionalSubstitutionPreservesTotalAndStudentRights() {
    enroll();
    managedFixture();
    var funding = funding();
    funding.configureLimit(new FundingRequestPort.LimitChange(context(), "COHORT", course, BigDecimal.ONE, 0));
    var key = credential();
    UUID teacher = funding.request(request(key, "0.10", context()));
    approvedFundingFixture(teacher);
    teacherGrantFixture(teacher);
    var backing = new JdbcFundingBacking(jdbc, new DataSourceTransactionManager(jdbc.getDataSource()),
        new ProviderCredentialRepository(jdbc, new ObjectMapper()), new ObjectMapper());
    backing.change(new FundingBackingPort.Change(context(), teacher, "FROZEN", null, 2, 2));
    var substitute = new FundingBackingPort.Substitution(context(), teacher, new BigDecimal("0.05"), 3, 2);
    UUID command = backing.substitute(substitute);
    assertThat(backing.substitute(substitute)).isEqualTo(command);
    assertThat(sourceFunding("ADMIN")).isEqualByComparingTo("0.05");
    assertThat(sourceFunding("TEACHER")).isEqualByComparingTo("0.05");
    assertThat(studentSum("allocated_usd")).isEqualByComparingTo("0.15");
    assertThat(jdbc.queryForObject("select llm.credit_positions_match(?)", Boolean.class, course)).isTrue();
  }

  private MarketCapacityPort.Order order(UUID cap, String reference, String amount) {
    // B7 test authority explicitly defines the package for direct-purchase fixtures.
    var terms = jdbc.queryForMap("select kind,state,offer_reference,package_credits,version from llm.credit_market_caps where id=?", cap);
    if ("DIRECT".equals(terms.get("kind")) && "OPEN".equals(terms.get("state")) && terms.get("package_credits") == null) {
      long credits = new BigDecimal(amount).multiply(new BigDecimal("100000")).longValueExact();
      market().bindPackage(new MarketCapacityPort.PackageBinding(context(), cap, (String) terms.get("offer_reference"),
          credits, ((Number) terms.get("version")).longValue()));
    }
    return new MarketCapacityPort.Order(context().checkpoint().scope(),
        new ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity("commercial-test-principal", null, "request",
            "00-11111111111111111111111111111111-1111111111111111-01"), UUID.randomUUID(), cap,
        reference, student, "DIRECT_PURCHASE", new BigDecimal(amount), "test-evidence");
  }

  @Test
  void transportKeyCannotCreateASecondCommercialOrder() {
    enroll();
    managedFixture();
    var market = market();
    UUID cap = market.configureCap(new MarketCapacityPort.Cap(context(), "transport-offer", "DIRECT_PURCHASE",
        new BigDecimal("0.10"), 0));
    var first = order(cap, "transport-first", "0.05");
    UUID id = market.reserve(first);
    assertThat(market.reserve(first)).isEqualTo(id);
    var conflicting = new MarketCapacityPort.Order(first.scope(), first.actor(), first.key(), cap,
        "transport-second", first.student(), first.acquisition(), first.amountUsd(), first.evidence());
    assertThatThrownBy(() -> market.reserve(conflicting)).isInstanceOf(RuntimeException.class);
    assertThat(jdbc.queryForObject("select count(*) from llm.credit_market_orders where course_cohort_id=?",
        Integer.class, course)).isEqualTo(1);
    market.deliver(first);
    market.deliver(first);
    assertThat(studentSum("allocated_usd")).isEqualByComparingTo("0.15");
  }

  private String orderState(UUID id) {
    return jdbc.queryForObject("select state from llm.credit_market_orders where id=?", String.class, id);
  }

  private BigDecimal purchasedFree() {
    return jdbc.queryForObject("select coalesce(sum(greatest(allocated_usd-consumed_usd-consumption_coverage_usd"
        + "-reserved_usd-reservation_coverage_usd,0)),0) from llm.credit_lot_positions where course_cohort_id=? and student_id=?"
        + " and acquisition in ('DIRECT_PURCHASE','AUCTION')", BigDecimal.class, course, student);
  }

  private BigDecimal studentSum(String dimension) {
    return jdbc.queryForObject("select sum(" + dimension + ") from llm.credit_lot_positions where course_cohort_id=?"
        + " and student_id=?", BigDecimal.class, course, student);
  }

  private JdbcMarketCapacity market() {
    var fake = new MarketPurchaseEvidencePort() {
      @Override
      public void requireEvidence(MarketCapacityPort.Order order, String action) {
        assertThat(order.evidence()).isEqualTo("test-evidence");
      }

      @Override
      public void requireCapRelease(MarketCapacityPort.Cap cap) {
        // Isolated internal test; no assertion about another team's protocol.
      }
    };
    return new JdbcMarketCapacity(jdbc, new DataSourceTransactionManager(jdbc.getDataSource()), new ObjectMapper(), java.util.Optional.of(fake));
  }

  private JdbcMarketCapacity closingMarket(JdbcTemplate database, boolean confirmed) {
    var fake = new MarketPurchaseEvidencePort() {
      @Override
      public void requireEvidence(MarketCapacityPort.Order order, String action) {
        assertThat(order.evidence()).isEqualTo("test-evidence");
      }

      @Override
      public void requireCapRelease(MarketCapacityPort.Cap cap) {
        // Financial fixture only; no external protocol is provisioned.
      }

      @Override
      public boolean canReleaseClosedOffer(MarketCapacityPort.Close close) {
        return confirmed;
      }
    };
    return new JdbcMarketCapacity(database, new DataSourceTransactionManager(database.getDataSource()),
        new ObjectMapper(), java.util.Optional.of(fake));
  }

  private void reconciles() {
    assertThat(jdbc.queryForObject("select llm.credit_positions_match(?) and llm.credit_facts_match(?)", Boolean.class, course, course)).isTrue();
    assertThat(jdbc.queryForObject("select not exists(select 1 from llm.credit_lot_positions where course_cohort_id=?"
        + " and cap_id is not null and (allocated_usd<0 or reserved_usd<0 or reserved_usd>allocated_usd))", Boolean.class, course)).isTrue();
    assertThat(jdbc.queryForObject("select not exists(select 1 from llm.credit_lot_positions where course_cohort_id=?"
        + " and (allocated_usd<0 or consumed_usd+consumption_coverage_usd<0"
        + " or reserved_usd+reservation_coverage_usd<0))", Boolean.class, course)).isTrue();
  }

  private JdbcTemplate independentDatabase() {
    return new JdbcTemplate(new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
  }

  private JdbcFundingBacking backing(JdbcTemplate database) {
    return new JdbcFundingBacking(database, new DataSourceTransactionManager(database.getDataSource()),
        new ProviderCredentialRepository(database, new ObjectMapper()), new ObjectMapper());
  }

  private UUID teacherSetup() {
    enroll();
    managedFixture();
    funding().configureLimit(new FundingRequestPort.LimitChange(context(), "COHORT", course, BigDecimal.ONE, 0));
    UUID source = funding().request(request(credential(), "0.10", context()));
    approvedFundingFixture(source);
    return source;
  }

  private UUID approvedTeacher(String amount, UUID owner) {
    ProviderCredentialPort.Credential key;
    try (var ignored = ownerScope()) {
      key = new ProviderCredentialRepository(jdbc, new ObjectMapper()).create(new ProviderCredentialPort.StoredCredential(
          new ProviderCredentialPort.CredentialIdentity(UUID.randomUUID(), "fake", "owned-financing"), null, Map.of(),
          new VaultSecret("test/only/not-accessed", 1), "test-mask", owner), owner);
    }
    var requestContext = new FundingRequestPort.Context(context().checkpoint(), owner, UUID.randomUUID());
    UUID source = funding().request(request(key, amount, requestContext));
    long version = jdbc.queryForObject("select version from llm.credit_economy_cohorts where course_cohort_id=?", Long.class, course);
    approvals().decide(new FundingApprovalPort.Decision(context(), source, true, 1, version));
    return source;
  }

  private void assignFinancially(UUID recipient, String total) {
    var repository = new ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseBudgetRepository(jdbc);
    new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource())).executeWithoutResult(status -> {
      repository.lockCourse(course);
      repository.appendAllocations("PROFESSOR_ASSIGNMENT", List.of(new ar.edu.utn.frc.tup.piv.llm.application.model.NewAllocation(
          course, recipient, new BigDecimal(total), "authorized financial fixture", UUID.randomUUID(),
          new ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity("test-service", actor, "request", "trace"))));
    });
  }

  private List<String> raceFinancially(Runnable first, Runnable second) throws Exception {
    var ready = new java.util.concurrent.CountDownLatch(2);
    var start = new java.util.concurrent.CountDownLatch(1);
    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      var futures = List.of(first, second).stream().map(action -> executor.submit(() -> {
        ready.countDown();
        assertThat(start.await(20, TimeUnit.SECONDS)).isTrue();
        try {
          action.run();
          return "OK";
        } catch (IllegalStateException conflict) {
          return "CONFLICT";
        } catch (ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure rejection) {
          if (rejection.reason() != ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure.Reason.INSUFFICIENT_BALANCE) {
            throw rejection;
          }
          return "CONFLICT";
        }
      })).toList();
      try {
        assertThat(ready.await(20, TimeUnit.SECONDS)).isTrue();
      } finally {
        start.countDown();
      }
      return List.of(futures.getFirst().get(20, TimeUnit.SECONDS), futures.getLast().get(20, TimeUnit.SECONDS));
    }
  }

  @Test
  void freezeRacingExposedSettlementKeepsConsumedHistoryAndOnlyFreezesRemainder() throws Exception {
    UUID source = teacherSetup();
    teacherGrantFixture(source);
    var database = independentDatabase();
    var ledger = new JdbcEconomicLedgerAdapter(jdbc, new DataSourceTransactionManager(jdbc.getDataSource()));
    var account = new EconomicAccount(EconomicAccount.Kind.STUDENT, course, student);
    ledger.open(new EconomicLedgerPort.AccountOpening(account, Instant.EPOCH, new BigDecimal("0.10"), "spent-admin"));
    var reserved = ledger.reserve(operation(account, new BigDecimal("0.04")), Duration.ofMinutes(1));
    var attempt = new EconomicLedgerPort.Attempt(UUID.randomUUID(), 1, new EconomicLedgerPort.Target("fake", "fake", null), null);
    ledger.authorize(reserved.claim(), attempt);
    ledger.record(attempt.id(), new PhysicalEvidence(PhysicalEvidence.Outcome.VALID, TokenUsage.unknown(), 10));
    assertThat(raceFinancially(() -> backing(database).change(new FundingBackingPort.Change(context(), source, "FROZEN", null, 2, 2)),
        () -> ledger.confirm(reserved.claim(), attempt.id()))).containsOnly("OK");
    assertThat(sourcePosting("TEACHER", "CONSUMPTION")).isEqualByComparingTo("0.04");
    assertThat(studentSum("reserved_usd")).isZero();
    assertThatThrownBy(() -> ledger.reserve(operation(account, new BigDecimal("0.01")), Duration.ofMinutes(1)))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure.class);
    reconciles();
  }

  @Test
  void freezeRacingPurchaseEitherRetainsOrderOrDeliversProtectedFrozenRights() throws Exception {
    UUID source = teacherSetup();
    assignFinancially(UUID.randomUUID(), "0.90");
    var market = closingMarket(independentDatabase(), true);
    UUID cap = market.configureCap(new MarketCapacityPort.Cap(context(), "freeze-purchase", "DIRECT_PURCHASE", new BigDecimal("0.05"), 0));
    var purchase = order(cap, "freeze-purchase-order", "0.05");
    market.reserve(purchase);
    var result = raceFinancially(() -> backing(jdbc).change(new FundingBackingPort.Change(context(), source, "FROZEN", null, 2, 2)),
        () -> market.deliver(purchase));
    assertThat(result.getFirst()).isEqualTo("OK");
    if ("OK".equals(result.getLast())) {
      assertThat(market.inspect(purchase).state()).isEqualTo("DELIVERED");
      assertThat(purchasedFree()).isEqualByComparingTo("0.05");
      var position = new JdbcCreditEconomyQueries(jdbc, new DataSourceTransactionManager(jdbc.getDataSource()))
          .student(purchase.scope(), student);
      assertThat(position.restrictions().purchasedFrozen()).isEqualTo("5000.000");
    } else {
      assertThat(market.inspect(purchase).state()).isEqualTo("RESERVED");
      assertThat(market.inspect(purchase.scope(), cap).amounts().reservedUsd()).isEqualByComparingTo("0.05");
      assertThat(purchasedFree()).isZero();
    }
    reconciles();
  }

  @Test
  void freezeRacingReactivationUsesOneSourceVersionAndCannotCreateFunding() throws Exception {
    UUID source = teacherSetup();
    UUID credential = jdbc.queryForObject("select credential_id from llm.credit_funding_sources where id=?", UUID.class, source);
    backing(jdbc).change(new FundingBackingPort.Change(context(), source, "FROZEN", null, 2, 2));
    var activate = new FundingBackingPort.Change(context(), source, "ACTIVE", credential, 3, 2);
    var freeze = new FundingBackingPort.Change(context(), source, "FROZEN", null, 3, 2);
    var result = raceFinancially(() -> backing(independentDatabase()).change(activate), () -> backing(jdbc).change(freeze));
    assertThat(result).containsExactlyInAnyOrder("OK", "CONFLICT");
    assertThat(sourceFunding("TEACHER")).isEqualByComparingTo("0.10");
    var winner = "OK".equals(result.getFirst()) ? activate : freeze;
    UUID command = backing(jdbc).change(winner);
    assertThat(backing(jdbc).change(winner)).isEqualTo(command);
    assertThat(jdbc.queryForObject("select version from llm.credit_funding_sources where id=?", Long.class, source)).isEqualTo(4);
    reconciles();
  }

  @Test
  void freezeRacingSubstitutionIsVersionedAndFullyReplacedSourceCannotReactivate() throws Exception {
    UUID source = teacherSetup();
    UUID credential = jdbc.queryForObject("select credential_id from llm.credit_funding_sources where id=?", UUID.class, source);
    backing(jdbc).change(new FundingBackingPort.Change(context(), source, "FROZEN", null, 2, 2));
    var replace = new FundingBackingPort.Substitution(context(), source, new BigDecimal("0.10"), 3, 2);
    var freeze = new FundingBackingPort.Change(context(), source, "FROZEN", null, 3, 2);
    var result = raceFinancially(() -> backing(independentDatabase()).substitute(replace), () -> backing(jdbc).change(freeze));
    assertThat(result).containsExactlyInAnyOrder("OK", "CONFLICT");
    if ("OK".equals(result.getLast())) {
      backing(jdbc).substitute(new FundingBackingPort.Substitution(context(), source, new BigDecimal("0.10"), 4, 2));
    }
    assertThat(sourceFunding("TEACHER")).isZero();
    assertThat(sourceFunding("ADMIN")).isEqualByComparingTo("0.10");
    long version = jdbc.queryForObject("select version from llm.credit_funding_sources where id=?", Long.class, source);
    assertThatThrownBy(() -> backing(jdbc).change(new FundingBackingPort.Change(context(), source, "ACTIVE", credential, version, 3)))
        .isInstanceOf(IllegalStateException.class);
    reconciles();
  }

  @Test
  void purchaseRacingFreeReductionCannotConfiscateAcquiredRights() throws Exception {
    enroll();
    managedFixture();
    var market = closingMarket(independentDatabase(), true);
    UUID cap = market.configureCap(new MarketCapacityPort.Cap(context(), "reduction-race", "DIRECT_PURCHASE", new BigDecimal("0.05"), 0));
    var purchase = order(cap, "reduction-race-order", "0.05");
    market.reserve(purchase);
    var result = raceFinancially(() -> market.deliver(purchase), () -> assignFinancially(student, "0.00"));
    assertThat(result.getFirst()).isEqualTo("OK");
    assertThat(purchasedFree()).isEqualByComparingTo("0.05");
    assertThat(studentSum("allocated_usd")).isEqualByComparingTo("OK".equals(result.getLast()) ? "0.05" : "0.15");
    reconciles();
  }

  @Test
  void twoConcurrentOrdersCannotUseTheLastCapTwice() throws Exception {
    enroll();
    managedFixture();
    var first = closingMarket(jdbc, true);
    var second = closingMarket(independentDatabase(), true);
    UUID cap = first.configureCap(new MarketCapacityPort.Cap(context(), "last-unit-cap", "DIRECT_PURCHASE", new BigDecimal("0.05"), 0));
    var a = order(cap, "last-unit-a", "0.05");
    var b = order(cap, "last-unit-b", "0.05");
    assertThat(raceFinancially(() -> first.reserve(a), () -> second.reserve(b))).containsOnly("OK");
    assertThat(List.of(first.inspect(a).state(), second.inspect(b).state())).containsExactlyInAnyOrder("RESERVED", "REJECTED");
    var winner = "RESERVED".equals(first.inspect(a).state()) ? a : b;
    first.deliver(winner);
    second.deliver(winner);
    assertThat(studentSum("allocated_usd")).isEqualByComparingTo("0.15");
    assertThat(first.inspect(a.scope(), cap).amounts().deliveredUsd()).isEqualByComparingTo("0.05");
    reconciles();
  }

  @Test
  void closureRacingReservationEitherClosesOrRetainsTheExistingOrder() throws Exception {
    enroll();
    managedFixture();
    var first = closingMarket(jdbc, true);
    var second = closingMarket(independentDatabase(), true);
    UUID cap = first.configureCap(new MarketCapacityPort.Cap(context(), "close-reserve-race", "DIRECT_PURCHASE", new BigDecimal("0.05"), 0));
    var purchase = order(cap, "close-reserve-race-order", "0.05");
    var result = raceFinancially(() -> first.close(new MarketCapacityPort.Close(context(), cap, 2)), () -> second.reserve(purchase));
    assertThat(result.getFirst()).isEqualTo("OK");
    if ("OK".equals(result.getLast())) {
      assertThat(first.inspect(purchase.scope(), cap).state()).isEqualTo("CLOSING");
      assertThat(first.inspect(purchase).state()).isEqualTo("RESERVED");
      second.deliver(purchase);
      first.close(new MarketCapacityPort.Close(context(), cap, 3));
    }
    assertThat(first.inspect(purchase.scope(), cap).state()).isEqualTo("CLOSED");
    reconciles();
  }

  @Test
  void closureRacingDeliveryDoesNotReleaseOrDeliverTheSameFragmentTwice() throws Exception {
    enroll();
    managedFixture();
    var first = closingMarket(jdbc, true);
    var second = closingMarket(independentDatabase(), true);
    UUID cap = first.configureCap(new MarketCapacityPort.Cap(context(), "close-deliver-race", "DIRECT_PURCHASE", new BigDecimal("0.05"), 0));
    var purchase = order(cap, "close-deliver-race-order", "0.05");
    first.reserve(purchase);
    assertThat(raceFinancially(() -> first.close(new MarketCapacityPort.Close(context(), cap, 2)), () -> second.deliver(purchase)))
        .containsOnly("OK");
    first.close(new MarketCapacityPort.Close(context(), cap, 3));
    second.deliver(purchase);
    assertThat(studentSum("allocated_usd")).isEqualByComparingTo("0.15");
    assertThat(first.inspect(purchase.scope(), cap).state()).isEqualTo("CLOSED");
    assertThat(first.inspect(purchase.scope(), cap).amounts().allocatedUsd()).isZero();
    reconciles();
  }

  @Test
  void selectiveFreezeSpansStudentsPurchasedRightsAndCapsButPreservesOtherTeachersAndAdmin() {
    enroll();
    managedFixture();
    UUID institutionalStudent = UUID.randomUUID();
    UUID secondStudent = UUID.randomUUID();
    assignFinancially(institutionalStudent, "0.90");
    funding().configureLimit(new FundingRequestPort.LimitChange(context(), "COHORT", course, BigDecimal.ONE, 0));
    UUID firstSource = approvedTeacher("0.30", actor);
    UUID secondSource = approvedTeacher("0.20", UUID.randomUUID());
    assignFinancially(student, "0.20");
    assignFinancially(secondStudent, "0.10");
    var market = closingMarket(jdbc, true);
    UUID firstCap = market.configureCap(new MarketCapacityPort.Cap(context(), "first-teacher", "DIRECT_PURCHASE", new BigDecimal("0.10"), 0));
    UUID secondCap = market.configureCap(new MarketCapacityPort.Cap(context(), "other-teacher", "DIRECT_PURCHASE", new BigDecimal("0.10"), 0));
    var base = order(firstCap, "second-student-purchase", "0.02");
    var purchase = new MarketCapacityPort.Order(base.scope(), base.actor(), base.key(), base.cap(), base.reference(),
        secondStudent, base.acquisition(), base.amountUsd(), base.evidence());
    market.reserve(purchase);
    market.deliver(purchase);
    var pending = order(firstCap, "retained-under-freeze", "0.02");
    market.reserve(pending);
    var ledger = new JdbcEconomicLedgerAdapter(jdbc, new DataSourceTransactionManager(jdbc.getDataSource()));
    var account = new EconomicAccount(EconomicAccount.Kind.STUDENT, course, student);
    ledger.open(new EconomicLedgerPort.AccountOpening(account, Instant.EPOCH, BigDecimal.ZERO, "multi-source"));
    var held = ledger.reserve(operation(account, new BigDecimal("0.12")), Duration.ofMinutes(1));
    var attempt = new EconomicLedgerPort.Attempt(UUID.randomUUID(), 1, new EconomicLedgerPort.Target("fake", "fake", null), null);
    ledger.authorize(held.claim(), attempt);
    backing(jdbc).change(new FundingBackingPort.Change(context(), firstSource, "FROZEN", null, 2, 3));
    assertThat(market.inspect(purchase.scope(), firstCap).amounts().frozenUsd()).isEqualByComparingTo("0.08");
    assertThat(market.inspect(purchase.scope(), firstCap).amounts().reservedUsd()).isEqualByComparingTo("0.02");
    assertThat(market.inspect(purchase.scope(), secondCap).amounts().availableUsd()).isEqualByComparingTo("0.10");
    var reads = new JdbcCreditEconomyQueries(jdbc, new DataSourceTransactionManager(jdbc.getDataSource()));
    assertThat(reads.student(purchase.scope(), secondStudent).restrictions().purchasedFrozen()).isEqualTo("2000.000");
    assertThat(reads.student(purchase.scope(), secondStudent).acquired().protectedTotal()).isEqualTo("2000.000");
    assertThatThrownBy(() -> assignFinancially(secondStudent, "0.01"))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure.class);
    assertThat(reads.student(purchase.scope(), institutionalStudent).balance().usable()).isEqualTo("90000.000");
    assertThat(jdbc.queryForObject("select backing from llm.credit_funding_sources where id=?", String.class, secondSource)).isEqualTo("ACTIVE");
    var denied = order(firstCap, "frozen-new-order", "0.02");
    market.reserve(denied);
    assertThat(market.inspect(denied).state()).isEqualTo("REJECTED");
    var otherOrigin = order(secondCap, "other-origin-still-usable", "0.01");
    market.reserve(otherOrigin);
    assertThat(market.inspect(otherOrigin).state()).isEqualTo("RESERVED");
    ledger.record(attempt.id(), new PhysicalEvidence(PhysicalEvidence.Outcome.VALID, TokenUsage.unknown(), 10));
    ledger.confirm(held.claim(), attempt.id());
    assertThat(studentSum("consumed_usd")).isEqualByComparingTo("0.12");
    assertThat(sourcePosting("TEACHER", "CONSUMPTION")).isEqualByComparingTo("0.02");
    assertThat(reads.student(purchase.scope(), secondStudent).balance().usable()).isEqualTo("0.000");
    reconciles();
  }

  @Test
  void substitutionPreservesExposedInferenceMarketHoldsAndRefundedPurchasedRights() {
    enroll();
    managedFixture();
    assignFinancially(UUID.randomUUID(), "0.90");
    funding().configureLimit(new FundingRequestPort.LimitChange(context(), "COHORT", course, BigDecimal.ONE, 0));
    UUID source = approvedTeacher("0.20", actor);
    UUID credential = jdbc.queryForObject("select credential_id from llm.credit_funding_sources where id=?", UUID.class, source);
    var market = closingMarket(jdbc, true);
    UUID cap = market.configureCap(new MarketCapacityPort.Cap(context(), "substituted-cap", "DIRECT_PURCHASE", new BigDecimal("0.05"), 0));
    var bought = order(cap, "bought-before-substitution", "0.05");
    market.reserve(bought);
    market.deliver(bought);
    UUID pendingCap = market.configureCap(new MarketCapacityPort.Cap(context(), "substituted-pending-cap", "DIRECT_PURCHASE",
        new BigDecimal("0.05"), 0));
    var pending = order(pendingCap, "pending-during-substitution", "0.02");
    market.reserve(pending);
    var ledger = new JdbcEconomicLedgerAdapter(jdbc, new DataSourceTransactionManager(jdbc.getDataSource()));
    ledger.open(new EconomicLedgerPort.AccountOpening(new EconomicAccount(EconomicAccount.Kind.STUDENT, course, student),
        Instant.EPOCH, BigDecimal.ZERO, "substitution-open"));
    var admitted = ledger.begin(costRequest("0.15"));
    var attempt = costAttempt();
    ledger.authorize(admitted.claim(), attempt, new BigDecimal("0.15"));
    ledger.record(attempt.attempt().id(), new PhysicalEvidence(PhysicalEvidence.Outcome.UNKNOWN, TokenUsage.unknown(), 10));
    ledger.finish(admitted.claim());
    assertThat(jdbc.queryForObject("select backing from llm.credit_funding_sources where id=?", String.class, source)).isEqualTo("ACTIVE");
    backing(jdbc).change(new FundingBackingPort.Change(context(), source, "FROZEN", null, 2, 2));
    var replacement = new FundingBackingPort.Substitution(context(), source, new BigDecimal("0.20"), 3, 2);
    UUID result = backing(jdbc).substitute(replacement);
    assertThat(backing(jdbc).substitute(replacement)).isEqualTo(result);
    assertThat(studentSum("reserved_usd")).isEqualByComparingTo("0.15");
    assertThat(market.inspect(pending.scope(), pendingCap).amounts().reservedUsd()).isEqualByComparingTo("0.02");
    assertThat(sourceFunding("TEACHER")).isZero();
    assertThat(sourceFunding("ADMIN")).isEqualByComparingTo("0.20");
    assertThat(jdbc.queryForObject("select count(*) from llm.credit_lots n join llm.credit_lots p on p.id=n.parent_id"
        + " join llm.credit_funding_sources s on s.id=n.source_id where n.course_cohort_id=? and s.kind='ADMIN'"
        + " and n.student_id is null and n.cap_id is null and n.fifo_at=p.fifo_at"
        + " and n.origin_funding_sequence=p.origin_funding_sequence", Integer.class, course)).isEqualTo(1);
    assertThatThrownBy(() -> backing(jdbc).change(new FundingBackingPort.Change(context(), source, "ACTIVE", credential, 4, 3)))
        .isInstanceOf(IllegalStateException.class);
    ledger.record(attempt.attempt().id(), costEvidence(120, TokenUsage.Quality.ESTIMATED));
    assertThat(purchasedFree()).isEqualByComparingTo("0.03");
    ledger.record(attempt.attempt().id(), costEvidence(100, TokenUsage.Quality.REPORTED));
    assertThat(purchasedFree()).isEqualByComparingTo("0.05");
    market.deliver(pending);
    market.deliver(pending);
    assertThat(purchasedFree()).isEqualByComparingTo("0.07");
    assertThat(studentSum("allocated_usd")).isEqualByComparingTo("0.17");
    assertThat(studentSum("consumed_usd")).isEqualByComparingTo("0.10");
    assertThat(sourceFunding("ADMIN")).isEqualByComparingTo("0.20");
    reconciles();
  }

  @Test
  void substitutionTransfersExposedUnassignedCollateralWithoutRecreditingConsumedTeacherFunds() {
    enroll();
    managedFixture();
    assignFinancially(UUID.randomUUID(), "0.90");
    funding().configureLimit(new FundingRequestPort.LimitChange(context(), "COHORT", course, BigDecimal.ONE, 0));
    UUID source = approvedTeacher("0.20", actor);
    var market = closingMarket(jdbc, true);
    UUID cap = market.configureCap(new MarketCapacityPort.Cap(context(), "loan-collateral", "DIRECT_PURCHASE", new BigDecimal("0.05"), 0));
    var purchase = order(cap, "loan-collateral-purchase", "0.05");
    market.reserve(purchase);
    market.deliver(purchase);
    var ledger = new JdbcEconomicLedgerAdapter(jdbc, new DataSourceTransactionManager(jdbc.getDataSource()));
    ledger.open(new EconomicLedgerPort.AccountOpening(new EconomicAccount(EconomicAccount.Kind.STUDENT, course, student),
        Instant.EPOCH, BigDecimal.ZERO, "loan-collateral-opening"));
    var first = ledger.begin(costRequest("0.10"));
    var second = ledger.begin(costRequest("0.05"));
    var earlier = costAttempt();
    var later = costAttempt();
    ledger.authorize(first.claim(), earlier, new BigDecimal("0.10"));
    ledger.authorize(second.claim(), later, new BigDecimal("0.05"));
    ledger.record(earlier.attempt().id(), costEvidence(150, TokenUsage.Quality.ESTIMATED));
    ledger.finish(first.claim());
    ledger.finish(second.claim());
    backing(jdbc).change(new FundingBackingPort.Change(context(), source, "FROZEN", null, 2, 2));
    backing(jdbc).substitute(new FundingBackingPort.Substitution(context(), source, new BigDecimal("0.15"), 3, 2));
    assertThat(studentSum("allocated_usd")).isEqualByComparingTo("0.15");
    assertThat(studentSum("reserved_usd")).isEqualByComparingTo("0.05");
    assertThat(sourceFunding("TEACHER")).isEqualByComparingTo("0.05");
    assertThat(sourceFunding("ADMIN")).isEqualByComparingTo("0.15");
    ledger.record(later.attempt().id(), costEvidence(50, TokenUsage.Quality.REPORTED));
    ledger.record(earlier.attempt().id(), costEvidence(100, TokenUsage.Quality.REPORTED));
    assertThat(studentSum("allocated_usd")).isEqualByComparingTo("0.15");
    assertThat(studentSum("consumed_usd")).isEqualByComparingTo("0.15");
    assertThat(studentSum("reserved_usd")).isZero();
    assertThat(purchasedFree()).isEqualByComparingTo("0.05");
    var reads = new JdbcCreditEconomyQueries(jdbc, new DataSourceTransactionManager(jdbc.getDataSource()));
    assertThat(reads.student(purchase.scope(), student).restrictions().purchasedFrozen()).isEqualTo("5000.000");
    assertThat(sourceFunding("ADMIN")).isEqualByComparingTo("0.15");
    reconciles();
  }

  @Test
  void credentialRotationRequiresFreshEconomicApprovalAndOldReplayCannotReactivateIt() {
    UUID source = teacherSetup();
    UUID credential = jdbc.queryForObject("select credential_id from llm.credit_funding_sources where id=?", UUID.class, source);
    var credentials = new ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialAdminRepository(
        jdbc, new ObjectMapper(), new ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext());
    try (var bound = ownerScope()) {
      credentials.rotate(credential, new VaultSecret("test/only/not-accessed", 2), "test-mask", actor);
    }
    assertThat(jdbc.queryForObject("select backing from llm.credit_funding_sources where id=?", String.class, source)).isEqualTo("REVIEW_REQUIRED");
    var activate = new FundingBackingPort.Change(context(), source, "ACTIVE", credential, 3, 2);
    UUID result = backing(jdbc).change(activate);
    assertThat(backing(jdbc).change(activate)).isEqualTo(result);
    try (var bound = ownerScope()) {
      credentials.rotate(credential, new VaultSecret("test/only/not-accessed", 3), "test-mask", actor);
    }
    assertThat(backing(jdbc).change(activate)).isEqualTo(result);
    assertThat(jdbc.queryForObject("select backing from llm.credit_funding_sources where id=?", String.class, source)).isEqualTo("REVIEW_REQUIRED");
    backing(jdbc).change(new FundingBackingPort.Change(context(), source, "ACTIVE", credential, 5, 2));
    assertThat(sourceFunding("TEACHER")).isEqualByComparingTo("0.10");
    reconciles();
  }

  @Test
  void approvedReplacementCredentialRestoresOnlyExistingBackingAndDetachesTheOldKey() {
    UUID source = teacherSetup();
    teacherGrantFixture(source);
    UUID old = jdbc.queryForObject("select credential_id from llm.credit_funding_sources where id=?", UUID.class, source);
    backing(jdbc).change(new FundingBackingPort.Change(context(), source, "FROZEN", null, 2, 2));
    var replacement = credential();
    var command = new FundingBackingPort.Change(context(), source, "ACTIVE", replacement.id(), 3, 2);
    UUID result = backing(jdbc).change(command);
    assertThat(backing(jdbc).change(command)).isEqualTo(result);
    assertThat(jdbc.queryForObject("select credential_id from llm.credit_funding_sources where id=?", UUID.class, source)).isEqualTo(replacement.id());
    try (var bound = ownerScope()) {
      new ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialAdminRepository(
          jdbc, new ObjectMapper(), new ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext())
          .rotate(old, new VaultSecret("test/only/not-accessed", 2), "test-mask", actor);
    }
    assertThat(jdbc.queryForObject("select backing from llm.credit_funding_sources where id=?", String.class, source)).isEqualTo("ACTIVE");
    assertThat(sourceFunding("TEACHER")).isEqualByComparingTo("0.10");
    assertThat(studentSum("allocated_usd")).isEqualByComparingTo("0.15");
    reconciles();
  }

  @Test
  void auctionCapCannotDeliverTheSameRewardUnderDifferentOrderReferences() {
    enroll();
    managedFixture();
    var market = closingMarket(jdbc, true);
    UUID cap = market.configureCap(new MarketCapacityPort.Cap(context(), "one-auction-reward", "AUCTION", new BigDecimal("0.10"), 0));
    var first = order(cap, "award-winner", "0.05");
    var award = new MarketCapacityPort.Order(first.scope(), first.actor(), first.key(), cap, first.reference(), student,
        "AUCTION", first.amountUsd(), first.evidence());
    market.reserve(award);
    market.deliver(award);
    var other = new MarketCapacityPort.Order(award.scope(), award.actor(), UUID.randomUUID(), cap, "duplicate-award", student,
        "AUCTION", award.amountUsd(), award.evidence());
    market.reserve(other);
    assertThat(market.inspect(other).state()).isEqualTo("REJECTED");
    assertThatThrownBy(() -> market.deliver(other)).isInstanceOf(IllegalStateException.class);
    assertThat(market.inspect(award.scope(), cap).amounts().deliveredUsd()).isEqualByComparingTo("0.05");
    assertThat(market.inspect(award.scope(), cap).amounts().availableUsd()).isZero();
    reconciles();
  }

  @Test
  void concurrentAuctionAdjudicationsCannotSplitOneRewardAcrossDifferentOrders() throws Exception {
    enroll();
    managedFixture();
    var first = closingMarket(jdbc, true);
    var second = closingMarket(independentDatabase(), true);
    UUID cap = first.configureCap(new MarketCapacityPort.Cap(context(), "concurrent-auction", "AUCTION", new BigDecimal("0.10"), 0));
    var base = order(cap, "award-a", "0.05");
    var a = new MarketCapacityPort.Order(base.scope(), base.actor(), base.key(), cap, base.reference(), student,
        "AUCTION", base.amountUsd(), base.evidence());
    var b = new MarketCapacityPort.Order(base.scope(), base.actor(), UUID.randomUUID(), cap, "award-b", student,
        "AUCTION", base.amountUsd(), base.evidence());
    assertThat(raceFinancially(() -> first.reserve(a), () -> second.reserve(b))).containsOnly("OK");
    assertThat(List.of(first.inspect(a).state(), second.inspect(b).state())).containsExactlyInAnyOrder("RESERVED", "REJECTED");
    var winner = "RESERVED".equals(first.inspect(a).state()) ? a : b;
    first.deliver(winner);
    second.deliver(winner);
    assertThat(first.inspect(base.scope(), cap).amounts().deliveredUsd()).isEqualByComparingTo("0.05");
    reconciles();
  }

  @Test
  void confirmedClosureReleasesUnreservedCapOnceAndCannotReopenItsIdentity() {
    enroll();
    managedFixture();
    var market = closingMarket(jdbc, true);
    UUID cap = market.configureCap(new MarketCapacityPort.Cap(context(), "close-free", "DIRECT_PURCHASE", new BigDecimal("0.20"), 0));
    var close = new MarketCapacityPort.Close(context(), cap, 1);
    UUID result = market.close(close);
    assertThat(market.close(close)).isEqualTo(result);
    var snapshot = market.inspect(context().checkpoint().scope(), cap);
    assertThat(snapshot.state()).isEqualTo("CLOSED");
    assertThat(snapshot.amounts().allocatedUsd()).isZero();
    assertThat(snapshot.version()).isEqualTo(2);
    assertThatThrownBy(() -> market.configureCap(new MarketCapacityPort.Cap(context(), "close-free", "DIRECT_PURCHASE", BigDecimal.ONE, 2)))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> market.reserve(order(cap, "after-close", "0.01"))).isInstanceOf(IllegalStateException.class);
    reconciles();
  }

  @Test
  void closureRetainsPendingOrderAndOnlyReleasesItsUnreservedRemainder() {
    enroll();
    managedFixture();
    var market = closingMarket(jdbc, true);
    UUID cap = market.configureCap(new MarketCapacityPort.Cap(context(), "close-held", "DIRECT_PURCHASE", new BigDecimal("0.20"), 0));
    var purchase = order(cap, "retained-order", "0.05");
    market.reserve(purchase);
    market.close(new MarketCapacityPort.Close(context(), cap, 2));
    var snapshot = market.inspect(purchase.scope(), cap);
    assertThat(snapshot.state()).isEqualTo("CLOSING");
    assertThat(snapshot.amounts().allocatedUsd()).isEqualByComparingTo("0.05");
    assertThat(snapshot.amounts().reservedUsd()).isEqualByComparingTo("0.05");
    market.deliver(purchase);
    market.deliver(purchase);
    assertThat(market.inspect(purchase).state()).isEqualTo("DELIVERED");
    assertThat(market.inspect(purchase.scope(), cap).amounts().allocatedUsd()).isZero();
    market.close(new MarketCapacityPort.Close(context(), cap, 3));
    var closed = market.inspect(purchase.scope(), cap);
    assertThat(closed.state()).as(closed.toString()).isEqualTo("CLOSED");
    assertThat(market.inspect(purchase.scope(), cap).amounts().deliveredUsd()).isEqualByComparingTo("0.05");
    assertThat(studentSum("allocated_usd")).isEqualByComparingTo("0.15");
    reconciles();
  }

  @Test
  void auctionClosureWithoutVerifiedAdjudicationRetainsTheWholeReward() {
    enroll();
    managedFixture();
    var pending = closingMarket(jdbc, false);
    UUID cap = pending.configureCap(new MarketCapacityPort.Cap(context(), "auction-pending", "AUCTION", new BigDecimal("0.10"), 0));
    var close = new MarketCapacityPort.Close(context(), cap, 1);
    pending.close(close);
    var snapshot = pending.inspect(context().checkpoint().scope(), cap);
    assertThat(snapshot.state()).isEqualTo("CLOSING");
    assertThat(snapshot.amounts().allocatedUsd()).isEqualByComparingTo("0.10");
    assertThat(snapshot.amounts().availableUsd()).isZero();
    var verified = closingMarket(jdbc, true);
    verified.close(close);
    assertThat(verified.inspect(context().checkpoint().scope(), cap).amounts().allocatedUsd()).isEqualByComparingTo("0.10");
    verified.close(new MarketCapacityPort.Close(context(), cap, 2));
    assertThat(verified.inspect(context().checkpoint().scope(), cap).state()).isEqualTo("CLOSED");
    reconciles();
  }

  @Test
  void unknownCommercialResultRetainsFundsUntilExplicitResolutionAndNeverInfersPayment() {
    enroll();
    managedFixture();
    var market = closingMarket(jdbc, true);
    UUID cap = market.configureCap(new MarketCapacityPort.Cap(context(), "uncertain-offer", "DIRECT_PURCHASE", new BigDecimal("0.10"), 0));
    var purchase = order(cap, "uncertain-order", "0.05");
    market.reserve(purchase);
    UUID id = market.uncertain(purchase);
    assertThat(market.uncertain(purchase)).isEqualTo(id);
    assertThat(market.inspect(purchase).state()).isEqualTo("RECONCILIATION_REQUIRED");
    market.close(new MarketCapacityPort.Close(context(), cap, 2));
    assertThat(market.inspect(purchase.scope(), cap).amounts().reservedUsd()).isEqualByComparingTo("0.05");
    assertThat(studentSum("allocated_usd")).isEqualByComparingTo("0.10");
    market.cancel(purchase);
    market.cancel(purchase);
    assertThat(market.uncertain(purchase)).isEqualTo(id);
    assertThat(market.inspect(purchase).state()).isEqualTo("CANCELLED");
    assertThatThrownBy(() -> market.deliver(purchase)).isInstanceOf(IllegalStateException.class);
    market.close(new MarketCapacityPort.Close(context(), cap, 3));
    assertThat(market.inspect(purchase.scope(), cap).state()).isEqualTo("CLOSED");
    reconciles();
  }

  @Test
  void missingCommercialAdapterCanStopAdmissionsButCannotReleaseCommitments() {
    enroll();
    managedFixture();
    UUID cap = market().configureCap(new MarketCapacityPort.Cap(context(), "no-adapter", "DIRECT_PURCHASE", new BigDecimal("0.10"), 0));
    var isolated = new JdbcMarketCapacity(jdbc, new DataSourceTransactionManager(jdbc.getDataSource()), new ObjectMapper(), java.util.Optional.empty());
    isolated.close(new MarketCapacityPort.Close(context(), cap, 1));
    assertThat(isolated.inspect(context().checkpoint().scope(), cap).state()).isEqualTo("CLOSING");
    assertThat(isolated.inspect(context().checkpoint().scope(), cap).amounts().allocatedUsd()).isEqualByComparingTo("0.10");
    assertThatThrownBy(() -> isolated.reserve(order(cap, "no-proof", "0.01"))).isInstanceOf(IllegalStateException.class);
    reconciles();
  }

  @Test
  void closingFrozenCapReturnsCapacityToTheSameRestrictedSource() {
    UUID source = teacherSetup();
    assignFinancially(UUID.randomUUID(), "0.90");
    var market = closingMarket(jdbc, true);
    UUID cap = market.configureCap(new MarketCapacityPort.Cap(context(), "frozen-closure", "DIRECT_PURCHASE", new BigDecimal("0.10"), 0));
    backing(jdbc).change(new FundingBackingPort.Change(context(), source, "FROZEN", null, 2, 2));
    market.close(new MarketCapacityPort.Close(context(), cap, 1));
    assertThat(market.inspect(context().checkpoint().scope(), cap).state()).isEqualTo("CLOSED");
    assertThat(sourceFunding("TEACHER")).isEqualByComparingTo("0.10");
    assertThat(new JdbcCreditEconomyQueries(jdbc, new DataSourceTransactionManager(jdbc.getDataSource()))
        .course(context().checkpoint().scope()).finances().distributable()).isEqualTo("0.000");
    reconciles();
  }

  @Test
  void closurePersistenceFailureRollsBackStateCapacityAndCommandThenSameIdentityCanRetry() {
    enroll();
    managedFixture();
    var market = closingMarket(jdbc, true);
    UUID cap = market.configureCap(new MarketCapacityPort.Cap(context(), "closure-rollback", "DIRECT_PURCHASE", new BigDecimal("0.10"), 0));
    var close = new MarketCapacityPort.Close(context(), cap, 1);
    long before = count("credit_commands");
    var failed = org.mockito.Mockito.spy(jdbc);
    org.mockito.Mockito.doAnswer(call -> {
      call.callRealMethod();
      throw new org.springframework.dao.DataAccessResourceFailureException("synthetic-closure-rollback");
    }).when(failed).update(org.mockito.ArgumentMatchers.startsWith("update llm.credit_market_caps set state="),
        org.mockito.ArgumentMatchers.any(Object[].class));
    assertThatThrownBy(() -> closingMarket(failed, true).close(close))
        .isInstanceOf(org.springframework.dao.DataAccessResourceFailureException.class);
    assertThat(count("credit_commands")).isEqualTo(before);
    assertThat(market.inspect(close.context().checkpoint().scope(), cap).state()).isEqualTo("OPEN");
    assertThat(market.inspect(close.context().checkpoint().scope(), cap).amounts().allocatedUsd()).isEqualByComparingTo("0.10");
    market.close(close);
    assertThat(market.inspect(close.context().checkpoint().scope(), cap).state()).isEqualTo("CLOSED");
    reconciles();
  }

  @Test
  void lostDeliveryCommitAcknowledgementIsRecoveredByIdentityWithoutAnotherAcquisition() {
    enroll();
    managedFixture();
    var market = market();
    UUID cap = market.configureCap(new MarketCapacityPort.Cap(context(), "lost-delivery", "DIRECT_PURCHASE", new BigDecimal("0.05"), 0));
    var purchase = order(cap, "lost-delivery-order", "0.05");
    market.reserve(purchase);
    var manager = new DataSourceTransactionManager(jdbc.getDataSource()) {
      @Override
      protected void doCommit(org.springframework.transaction.support.DefaultTransactionStatus status) {
        super.doCommit(status);
        throw new org.springframework.transaction.TransactionSystemException("synthetic-lost-commit-acknowledgement");
      }
    };
    var evidence = new MarketPurchaseEvidencePort() {
      @Override
      public void requireEvidence(MarketCapacityPort.Order order, String action) {
        assertThat(order.reference()).isEqualTo(purchase.reference());
      }

      @Override
      public void requireCapRelease(MarketCapacityPort.Cap command) {
        throw new IllegalStateException("No cap release evidence in this fixture");
      }
    };
    var uncertain = new JdbcMarketCapacity(jdbc, manager, new ObjectMapper(), java.util.Optional.of(evidence));
    assertThatThrownBy(() -> uncertain.deliver(purchase)).isInstanceOf(org.springframework.transaction.TransactionSystemException.class);
    assertThat(market.inspect(purchase).state()).isEqualTo("DELIVERED");
    market.deliver(purchase);
    assertThat(studentSum("allocated_usd")).isEqualByComparingTo("0.15");
    assertThat(purchasedFree()).isEqualByComparingTo("0.05");
    assertThat(jdbc.queryForObject("select count(*) from llm.student_ai_allocation where course_cohort_id=? and source='MARKET_PURCHASE'",
        Integer.class, course)).isEqualTo(1);
    reconciles();
  }

  @Test
  void pendingFundingIsIdempotentAuditedAndNeverIncreasesCapacity() {
    enroll();
    var funding = funding();
    var credential = credential();
    funding.configureLimit(new FundingRequestPort.LimitChange(context(), "COHORT", course, BigDecimal.ONE, 0));
    var request = request(credential, "0.60", context());
    assertThatThrownBy(() -> funding.request(request)).isInstanceOf(IllegalStateException.class);
    managedFixture();
    UUID source = funding.request(request);
    assertThat(funding.request(request)).isEqualTo(source);
    assertThat(position("funding_usd", null)).isEqualByComparingTo("1");
    assertThat(count("credit_lots")).isEqualTo(2);
    assertThat(jdbc.queryForObject("select approval from llm.credit_funding_sources where id=?", String.class, source)).isEqualTo("PENDING");
    assertThatThrownBy(() -> funding.request(request(credential, "0.50", request.context())))
        .isInstanceOf(IdempotencyConflictException.class);
    assertThatThrownBy(() -> funding.request(request(credential, "0.50", context()))).isInstanceOfSatisfying(
        FundingRequestRejectedException.class, rejected -> assertThat(rejected.reason()).isEqualTo(Reason.LIMIT_EXHAUSTED));
    assertThatThrownBy(() -> funding.configureLimit(new FundingRequestPort.LimitChange(context(), "COHORT", course,
        new BigDecimal("0.50"), 1))).isInstanceOf(IllegalStateException.class);
    var cancellation = new FundingRequestPort.Cancellation(context(), source);
    funding.cancel(cancellation);
    funding.cancel(cancellation);
    assertThat(funding.request(request(credential, "1", context()))).isNotEqualTo(source);
    assertThat(jdbc.queryForObject("select count(*) from llm.credit_commands where course_cohort_id=?"
        + " and operation='funding.request' and actor_user_id=? and result->'payload'->>'amount' is not null",
        Long.class, course, actor)).isEqualTo(2);
  }

  @Test
  void concurrentPendingRequestsCannotOversubscribeLimit() throws Exception {
    enroll();
    managedFixture();
    var funding = funding();
    var credential = credential();
    funding.configureLimit(new FundingRequestPort.LimitChange(context(), "COHORT", course, BigDecimal.ONE, 0));
    Callable<String> request = () -> {
      try {
        funding.request(request(credential, "0.60", context()));
        return "PENDING";
      } catch (IllegalStateException rejected) {
        return "LIMIT";
      }
    };
    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      var first = executor.submit(request);
      var second = executor.submit(request);
      assertThat(List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
          .containsExactlyInAnyOrder("PENDING", "LIMIT");
    }
    assertThat(count("credit_funding_sources")).isEqualTo(2);
  }

  @Test
  void requestCannotForgeGroupRevisionOrCredentialOwnership() {
    enroll();
    managedFixture();
    var funding = funding();
    var credential = credential();
    assertThatThrownBy(() -> funding.request(request(credential, "0.10", context()))).isInstanceOfSatisfying(
        FundingRequestRejectedException.class, rejected -> assertThat(rejected.reason()).isEqualTo(Reason.LIMITS_REQUIRED));
    funding.configureLimit(new FundingRequestPort.LimitChange(context(), "COHORT", course, BigDecimal.ONE, 0));
    var good = request(credential, "0.10", context());
    var foreign = new FundingRequestPort.Context(good.context().checkpoint(), UUID.randomUUID(), UUID.randomUUID());
    assertThatThrownBy(() -> funding.request(request(credential, "0.10", foreign))).isInstanceOfSatisfying(
        FundingRequestRejectedException.class, rejected -> assertThat(rejected.reason()).isEqualTo(Reason.CREDENTIAL_UNAVAILABLE));
    assertThatThrownBy(() -> funding.request(new FundingRequestPort.Request(context(), credential.id(),
        "b".repeat(64), null, new BigDecimal("0.10")))).isInstanceOfSatisfying(
        FundingRequestRejectedException.class, rejected -> assertThat(rejected.reason()).isEqualTo(Reason.CREDENTIAL_UNAVAILABLE));
    assertThatThrownBy(() -> funding.request(new FundingRequestPort.Request(context(), credential.id(),
        CredentialRevision.of(credential), UUID.randomUUID(), new BigDecimal("0.10")))).isInstanceOfSatisfying(
        FundingRequestRejectedException.class, rejected -> assertThat(rejected.reason()).isEqualTo(Reason.CREDENTIAL_UNAVAILABLE));
    assertThat(count("credit_funding_sources")).isEqualTo(1);
  }

  @Test
  void verifiedSharedGroupLimitsRequestsAcrossCohortsAndCannotBeOmitted() {
    enroll();
    managedFixture();
    var funding = funding();
    var credential = credential();
    UUID group = UUID.randomUUID();
    UUID groupPolicy = funding.configureLimit(new FundingRequestPort.LimitChange(context(), "BACKING_GROUP", group, BigDecimal.ONE, 0));
    funding.configureLimit(new FundingRequestPort.LimitChange(context(), "COHORT", course, BigDecimal.ONE, 0));
    jdbc.update("update llm.provider_credentials set credit_backing_policy_id=? where id=?", groupPolicy, credential.id());
    assertThatThrownBy(() -> funding.request(request(credential, "0.10", context()))).isInstanceOfSatisfying(
        FundingRequestRejectedException.class, rejected -> assertThat(rejected.reason()).isEqualTo(Reason.CREDENTIAL_UNAVAILABLE));
    funding.requestOwned(context(), credential.id(), new BigDecimal("0.60"));

    UUID other = UUID.randomUUID();
    jdbc.update("insert into llm.course_organizations(course_id,organization_id) values (?,?)", other, organization);
    jdbc.queryForObject("select llm.credit_import_cohort(?,?,?,'request','trace')", Object.class, other, organization, "other-approved-cut");
    jdbc.update("update llm.credit_economy_cohorts set mode='MANAGED',transition_reference='test-transition' where course_cohort_id=?", other);
    var otherContext = new FundingRequestPort.Context(new CreditProvenancePort.Checkpoint(
        new CreditProvenancePort.Scope(organization, other), "other-evidence", "request",
        "00-11111111111111111111111111111111-1111111111111111-01"), actor, UUID.randomUUID());
    funding.configureLimit(new FundingRequestPort.LimitChange(otherContext, "COHORT", other, BigDecimal.ONE, 0));
    var otherRequest = new FundingRequestPort.Request(otherContext, credential.id(), CredentialRevision.of(credential), group, new BigDecimal("0.60"));
    assertThatThrownBy(() -> funding.request(otherRequest)).isInstanceOf(IllegalStateException.class);
    assertThat(jdbc.queryForObject("select count(*) from llm.credit_funding_sources where course_cohort_id=? and kind='TEACHER'",
        Long.class, other)).isZero();
  }

  @Test
  void failedDurableAuditRollsBackPolicyAndQuota() throws Exception {
    enroll();
    var mapper = org.mockito.Mockito.mock(ObjectMapper.class);
    org.mockito.Mockito.when(mapper.writeValueAsString(org.mockito.ArgumentMatchers.any()))
        .thenThrow(new com.fasterxml.jackson.core.JsonProcessingException("synthetic serialization failure") { });
    var funding = new JdbcFundingRequests(jdbc, new DataSourceTransactionManager(jdbc.getDataSource()),
        new ProviderCredentialRepository(jdbc, new ObjectMapper()), mapper);
    long commands = count("credit_commands");
    assertThatThrownBy(() -> funding.configureLimit(new FundingRequestPort.LimitChange(context(), "COHORT", course, BigDecimal.ONE, 0)))
        .isInstanceOf(IllegalStateException.class);
    assertThat(count("credit_commands")).isEqualTo(commands);
    assertThat(jdbc.queryForObject("select count(*) from llm.credit_funding_policies where subject_id=?", Long.class, course)).isZero();
  }

  @Test
  void independentApprovalBlocksUnattributedWritersRatherThanInventingLegacyOrigin() {
    enroll();
    managedFixture();
    var funding = funding();
    funding.configureLimit(new FundingRequestPort.LimitChange(context(), "COHORT", course, BigDecimal.ONE, 0));
    UUID pending = funding.request(request(credential(), "0.10", context()));
    var budgets = new ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseBudgetRepository(jdbc);
    assertThat(budgets.requiresContributionCommand(course)).isFalse();
    approvedFundingFixture(pending);
    assertThat(budgets.requiresContributionCommand(course)).isTrue();
    var ledger = new JdbcEconomicLedgerAdapter(jdbc, new DataSourceTransactionManager(jdbc.getDataSource()));
    var account = new EconomicAccount(EconomicAccount.Kind.STUDENT, course, student);
    ledger.open(new EconomicLedgerPort.AccountOpening(account, Instant.EPOCH, BigDecimal.ZERO, "zero-opening"));
    assertThat(position("consumed_usd", student)).isZero();
    assertThatThrownBy(() -> budget(3, "2")).isInstanceOf(RuntimeException.class);
    assertThat(budgets.latestBudget(course).orElseThrow().totalUsd()).isEqualByComparingTo("1.10");
    jdbc.update("update llm.credit_funding_sources set backing='FROZEN' where id=?", pending);
    assertThat(budgets.requiresContributionCommand(course)).isTrue();
  }

  @Test
  void institutionalCommandChangesOnlyItsOwnComponentAndWithdrawsNewestFreeLots() {
    enroll();
    managedFixture();
    var funding = funding();
    funding.configureLimit(new FundingRequestPort.LimitChange(context(), "COHORT", course, BigDecimal.ONE, 0));
    approvedFundingFixture(funding.request(request(credential(), "0.10", context())));
    var budgets = new ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseBudgetRepository(jdbc);
    var admin = new JdbcFundingAdministration(jdbc, new DataSourceTransactionManager(jdbc.getDataSource()), budgets, new ObjectMapper());
    var command = new FundingAdministrationPort.Contribution(context(), new BigDecimal("1.20"), 2);
    UUID original = admin.fixContribution(command);
    assertThat(admin.fixContribution(command)).isEqualTo(original);
    assertThat(budgets.latestBudget(course).orElseThrow().totalUsd()).isEqualByComparingTo("1.30");
    assertThat(sourceFunding("TEACHER")).isEqualByComparingTo("0.10");
    assertThat(sourceFunding("LEGACY_UNKNOWN")).isEqualByComparingTo("1");
    admin.fixContribution(new FundingAdministrationPort.Contribution(context(), new BigDecimal("1.10"), 3));
    assertThat(budgets.latestBudget(course).orElseThrow().totalUsd()).isEqualByComparingTo("1.20");
    assertThat(sourceFunding("ADMIN")).isEqualByComparingTo("0.10");
    assertThat(sourceFunding("LEGACY_UNKNOWN")).isEqualByComparingTo("1");
    assertThatThrownBy(() -> admin.fixContribution(new FundingAdministrationPort.Contribution(context(), BigDecimal.ZERO, 4)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(budgets.latestBudget(course).orElseThrow().totalUsd()).isEqualByComparingTo("1.20");
    assertThat(jdbc.queryForObject("select llm.credit_positions_match(?)", Boolean.class, course)).isTrue();
  }

  private BigDecimal sourceFunding(String kind) {
    return jdbc.queryForObject("select coalesce(sum(p.funding_usd),0) from llm.credit_lot_positions p"
        + " join llm.credit_funding_sources s on s.id=p.source_id where p.course_cohort_id=? and s.kind=?",
        BigDecimal.class, course, kind);
  }

  @Test
  void economicApproverCanDifferFromCredentialOwnerAndCannotApproveTwice() {
    enroll();
    managedFixture();
    var funding = funding();
    funding.configureLimit(new FundingRequestPort.LimitChange(context(), "COHORT", course, BigDecimal.ONE, 0));
    UUID source = funding.request(request(credential(), "0.60", context()));
    var approver = new FundingRequestPort.Context(context().checkpoint(), UUID.randomUUID(), UUID.randomUUID());
    var decision = new FundingApprovalPort.Decision(approver, source, true, 1, 1);
    UUID result = approvals().decide(decision);
    assertThat(approvals().decide(decision)).isEqualTo(result);
    assertThat(sourceFunding("TEACHER")).isEqualByComparingTo("0.60");
    assertThat(jdbc.queryForObject("select created_by from llm.course_ai_budget where course_cohort_id=? order by version desc limit 1",
        UUID.class, course)).isEqualTo(approver.actor());
    assertThatThrownBy(() -> funding.cancel(new FundingRequestPort.Cancellation(context(), source))).isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> funding.request(request(credential(), "0.50", context()))).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void revokedCredentialPreventsApprovalButNotEconomicRejectionOrQuotaRelease() {
    enroll();
    managedFixture();
    var funding = funding();
    var credential = credential();
    funding.configureLimit(new FundingRequestPort.LimitChange(context(), "COHORT", course, BigDecimal.ONE, 0));
    UUID source = funding.request(request(credential, "1", context()));
    jdbc.update("update llm.provider_credentials set state='DISABLED' where id=?", credential.id());
    assertThatThrownBy(() -> approvals().decide(new FundingApprovalPort.Decision(context(), source, true, 1, 1)))
        .isInstanceOf(IllegalStateException.class);
    assertThat(sourceFunding("TEACHER")).isZero();
    approvals().decide(new FundingApprovalPort.Decision(context(), source, false, 1, 1));
    assertThat(funding.request(request(credential(), "1", context()))).isNotNull();
    assertThat(sourceFunding("TEACHER")).isZero();
  }

  @Test
  void concurrentApprovalsPreserveVersionAndCanRetryPendingSourceWithoutDuplicateFunding() throws Exception {
    enroll();
    managedFixture();
    var funding = funding();
    funding.configureLimit(new FundingRequestPort.LimitChange(context(), "COHORT", course, BigDecimal.ONE, 0));
    var credential = credential();
    UUID first = funding.request(request(credential, "0.40", context()));
    UUID second = funding.request(request(credential, "0.60", context()));
    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      var a = executor.submit(() -> decideOrConflict(first));
      var b = executor.submit(() -> decideOrConflict(second));
      assertThat(List.of(a.get(10, TimeUnit.SECONDS), b.get(10, TimeUnit.SECONDS))).containsExactlyInAnyOrder("APPROVED", "CONFLICT");
    }
    UUID pending = jdbc.queryForObject("select id from llm.credit_funding_sources where course_cohort_id=? and approval='PENDING'",
        UUID.class, course);
    approvals().decide(new FundingApprovalPort.Decision(context(), pending, true, 1, 2));
    assertThat(sourceFunding("TEACHER")).isEqualByComparingTo("1");
    assertThat(jdbc.queryForObject("select total_usd from llm.course_ai_budget where course_cohort_id=? order by version desc limit 1",
        BigDecimal.class, course)).isEqualByComparingTo("2");
  }

  private String decideOrConflict(UUID source) {
    try {
      approvals().decide(new FundingApprovalPort.Decision(context(), source, true, 1, 1));
      return "APPROVED";
    } catch (IllegalStateException conflict) {
      return "CONFLICT";
    }
  }

  private void approvedFundingFixture(UUID source) {
    var decision = new FundingApprovalPort.Decision(context(), source, true, 1, 1);
    UUID command = approvals().decide(decision);
    assertThat(approvals().decide(decision)).isEqualTo(command);
  }

  private JdbcFundingApprovals approvals() {
    var mapper = new ObjectMapper();
    return new JdbcFundingApprovals(jdbc, new DataSourceTransactionManager(jdbc.getDataSource()),
        new ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseBudgetRepository(jdbc),
        new ProviderCredentialRepository(jdbc, mapper), mapper);
  }

  /** Humano autenticado con correlación real, como la que reciben los writers legacy. */
  private ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity humanActor() {
    return ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity.ofUser(actor, "provenance-request",
        "00-22222222222222222222222222222222-2222222222222222-01");
  }

  private void managedFixture() {
    // Approved-transition fixture only: there is no production activation command in this increment.
    jdbc.update("update llm.credit_economy_cohorts set mode='MANAGED',transition_reference='approved-test-frontend'"
        + " where course_cohort_id=?", course);
  }

  private JdbcFundingRequests funding() {
    var mapper = new ObjectMapper();
    return new JdbcFundingRequests(jdbc, new DataSourceTransactionManager(jdbc.getDataSource()),
        new ProviderCredentialRepository(jdbc, mapper), mapper);
  }

  private ProviderCredentialPort.Credential credential() {
    try (var ignored = ownerScope()) {
      return new ProviderCredentialRepository(jdbc, new ObjectMapper()).create(new ProviderCredentialPort.StoredCredential(
          new ProviderCredentialPort.CredentialIdentity(UUID.randomUUID(), "fake", "test-personal"), null, Map.of(),
          new VaultSecret("test/only/not-accessed", 1), "test-mask", actor), actor);
    }
  }

  private FundingRequestPort.Context context() {
    var scope = new CreditProvenancePort.Scope(organization, course);
    return new FundingRequestPort.Context(new CreditProvenancePort.Checkpoint(scope, "approved-evidence", "request",
        "00-11111111111111111111111111111111-1111111111111111-01"), actor, UUID.randomUUID());
  }

  private FundingRequestPort.Request request(ProviderCredentialPort.Credential credential, String amount, FundingRequestPort.Context context) {
    return new FundingRequestPort.Request(context, credential.id(), CredentialRevision.of(credential), null, new BigDecimal(amount));
  }

  private LogicalOperation operation(EconomicAccount account) {
    return operation(account, new BigDecimal("0.03"));
  }

  private LogicalOperation operation(EconomicAccount account, BigDecimal amount) {
    return new LogicalOperation(new LogicalOperation.Key("test-service", "test-operation", UUID.randomUUID(), "a".repeat(64)),
        account, new LogicalOperation.Terms(ModelFunction.TUTOR, "test-fixed", amount),
        new LogicalOperation.Trace("test-request", "00-11111111111111111111111111111111-1111111111111111-01"),
        new AiCallAttribution(AiCallDomain.TUTOR, course, student));
  }

  private void enroll() {
    jdbc.queryForObject("select llm.credit_import_cohort(?,?,?,'checkpoint-test','00-11111111111111111111111111111111-1111111111111111-01')",
        Object.class, course, organization, "approved-test-cut");
  }

  private void budget(int version, String amount) {
    jdbc.update("insert into llm.course_ai_budget(course_cohort_id,version,total_usd,created_by) values (?,?,?,?)",
        course, version, new BigDecimal(amount), actor);
  }

  private void allocation(String amount) {
    jdbc.update("insert into llm.student_ai_allocation(course_cohort_id,student_id,allocated_usd,source,idempotency_key,created_by)"
        + " values (?,?,?,'PROFESSOR_ASSIGNMENT',?,?)", course, student, new BigDecimal(amount), UUID.randomUUID(), actor);
  }

  private long count(String table) {
    return jdbc.queryForObject("select count(*) from llm." + table + " where course_cohort_id=?", Long.class, course);
  }

  private BigDecimal position(String field, UUID learner) {
    return jdbc.queryForObject("select " + field + " from llm.credit_lot_positions where course_cohort_id=?"
        + " and student_id is not distinct from ?::uuid", BigDecimal.class, course, learner);
  }

  // Rotar exige la organización de la llamada (PR 2); la key personal pasa en cualquiera.
  private ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext.Binding ownerScope() {
    return new ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext().bindOrganization(organization);
  }
}
