package ar.edu.utn.frc.tup.piv.llm.it;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.JdbcEconomicLedgerAdapter;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort.AccountOpening;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort.Attempt;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort.Target;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicAccount;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.LogicalOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PhysicalEvidence;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PriceSnapshot;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.TokenUsage;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Medición opt-in (-Dllm.credit-overhead=true) del sobrecosto de la procedencia de Créditos en el
 * ciclo económico de cada llamada de IA: reservar, autorizar, registrar evidencia y confirmar, cada
 * paso en su transacción con el timeout real de 2 s. La base deshabilita solo los triggers credit_*
 * sobre una cohorte no incorporada. No llama proveedores.
 */
@EnabledIfSystemProperty(named = "llm.credit-overhead", matches = "true")
class CreditLedgerOverheadIT {
  private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(
      DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));
  private static final UUID TEACHER = UUID.fromString("10000000-0000-4000-8000-000000000001");
  private static final int WARMUP = 20;
  private static final int SAMPLES = 150;
  private static final List<String> LEDGER_TABLES = List.of("gateway_economic_accounts", "gateway_economic_operations",
      "gateway_economic_requests", "gateway_economic_attempt_balances", "gateway_economic_entries",
      "course_ai_budget", "student_ai_allocation");
  private static JdbcTemplate jdbc;
  private static JdbcEconomicLedgerAdapter ledger;

  @BeforeAll
  static void migrate() {
    POSTGRES.start();
    Flyway.configure()
        .placeholders(java.util.Map.of("existing_data_organization_id", "a0000000-0000-4000-8000-000000000001")).dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
        .schemas("llm").defaultSchema("llm").createSchemas(true).load().migrate();
    jdbc = new JdbcTemplate(new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(),
        POSTGRES.getPassword()));
    ledger = new JdbcEconomicLedgerAdapter(jdbc, new DataSourceTransactionManager(jdbc.getDataSource()),
        new AuditRepository(jdbc));
  }

  @AfterAll
  static void stop() {
    POSTGRES.stop();
  }

  @Test
  void measuresProvenanceOverheadOnTheInferenceCycle() throws IOException {
    List<Result> results = new ArrayList<>();
    setCreditTriggers(false);
    results.add(measure("Base: no incorporada, triggers credit_* deshabilitados", 1, Mode.NONE));
    setCreditTriggers(true);
    results.add(measure("No incorporada (todas las cohortes hoy)", 1, Mode.NONE));
    results.add(measure("No incorporada, cohorte de 1.000 alumnos", 1_000, Mode.NONE));
    results.add(measure("TRACKING, 50 alumnos", 50, Mode.TRACKING));
    results.add(measure("TRACKING, 1.000 alumnos", 1_000, Mode.TRACKING));
    results.add(measure("MANAGED, 50 alumnos", 50, Mode.MANAGED));
    results.add(measure("MANAGED, 1.000 alumnos", 1_000, Mode.MANAGED));

    StringBuilder table = new StringBuilder("| Escenario | p50 ms | p95 ms | máx ms | fallas |\n|---|---:|---:|---:|---:|\n");
    for (Result r : results) {
      table.append(String.format(Locale.ROOT, "| %s | %.1f | %.1f | %.1f | %d |%n", r.name(), r.p50(), r.p95(), r.max(),
          r.failures()));
    }
    System.out.println("[credit-overhead] ciclo reservar+autorizar+registrar+confirmar, " + SAMPLES + " muestras\n"
        + table);
    Path report = Path.of("target", "credit-overhead.md");
    Files.createDirectories(report.getParent());
    Files.writeString(report, table, StandardCharsets.UTF_8);
    for (Result r : results) {
      assertEquals(0, r.failures(), r.name() + " no debe agotar el timeout económico de 2 s");
      assertTrue(r.max() < 2_000, r.name() + " superó el timeout económico");
    }
  }

  private Result measure(String name, int students, Mode mode) {
    UUID course = UUID.randomUUID();
    UUID organization = UUID.randomUUID();
    UUID measured = UUID.randomUUID();
    jdbc.update("insert into llm.course_organizations(course_id,organization_id) values (?,?)", course, organization);
    jdbc.update("insert into llm.course_ai_budget(course_cohort_id,version,total_usd,created_by) values (?,1,?,?)",
        course, new BigDecimal(students * 100L + 1_000), TEACHER);
    List<UUID> everyone = new ArrayList<>();
    everyone.add(measured);
    for (int i = 1; i < students; i++) {
      everyone.add(UUID.randomUUID());
    }
    for (UUID student : everyone) {
      BigDecimal allocated = student.equals(measured) ? new BigDecimal("900") : new BigDecimal("50");
      jdbc.update("insert into llm.student_ai_allocation"
          + "(course_cohort_id,student_id,allocated_usd,source,idempotency_key,created_by,created_at)"
          + " values (?,?,?,'ADMIN_POOL',?,?,clock_timestamp())", course, student, allocated, UUID.randomUUID(), TEACHER);
      ledger.open(new AccountOpening(new EconomicAccount(EconomicAccount.Kind.STUDENT, course, student), Instant.EPOCH,
          BigDecimal.ZERO, "overhead-opening"));
    }
    if (mode != Mode.NONE) {
      jdbc.queryForObject("select llm.credit_import_cohort(?,?,?,'overhead-it',"
          + "'00-11111111111111111111111111111111-1111111111111111-01')", Object.class, course, organization,
          "overhead-checkpoint");
    }
    if (mode == Mode.MANAGED) {
      jdbc.update("update llm.credit_economy_cohorts set mode='MANAGED',transition_reference='overhead-test'"
          + " where course_cohort_id=?", course);
    }
    var account = new EconomicAccount(EconomicAccount.Kind.STUDENT, course, measured);
    List<Double> samples = new ArrayList<>();
    int failures = 0;
    for (int i = 0; i < WARMUP + SAMPLES; i++) {
      long start = System.nanoTime();
      try {
        cycle(account, course, measured);
      } catch (RuntimeException failure) {
        failures++;
        continue;
      }
      if (i >= WARMUP) {
        samples.add((System.nanoTime() - start) / 1_000_000.0);
      }
    }
    Collections.sort(samples);
    return new Result(name, percentile(samples, 0.50), percentile(samples, 0.95),
        samples.isEmpty() ? 0 : samples.get(samples.size() - 1), failures);
  }

  private void cycle(EconomicAccount account, UUID course, UUID student) {
    var operation = new LogicalOperation(new LogicalOperation.Key("overhead-service", "overhead-op", UUID.randomUUID(),
        "a".repeat(64)), account, new LogicalOperation.Terms(ModelFunction.TUTOR, "synthetic-v1", new BigDecimal("0.5")),
        new LogicalOperation.Trace("request", "synthetic-trace"), new AiCallAttribution(AiCallDomain.TUTOR, course, student));
    var reservation = ledger.reserve(operation, Duration.ofMinutes(1));
    var attempt = new Attempt(UUID.randomUUID(), 1, new Target("A", "synthetic-model", UUID.randomUUID()),
        new PriceSnapshot(BigDecimal.ONE, new BigDecimal("2"), "synthetic-v1", Instant.EPOCH));
    ledger.authorize(reservation.claim(), attempt);
    ledger.record(attempt.id(), new PhysicalEvidence(PhysicalEvidence.Outcome.VALID,
        new TokenUsage(100, 20, TokenUsage.Quality.REPORTED), 10));
    ledger.confirm(reservation.claim(), attempt.id());
  }

  private static void setCreditTriggers(boolean enabled) {
    var triggers = jdbc.queryForList("select c.relname || '|' || t.tgname from pg_trigger t"
        + " join pg_class c on c.oid=t.tgrelid join pg_namespace n on n.oid=c.relnamespace"
        + " where n.nspname='llm' and t.tgname like 'credit\\_%' and c.relname = any(?)", String.class,
        (Object) LEDGER_TABLES.toArray(String[]::new));
    for (String trigger : triggers) {
      String[] parts = trigger.split("\\|");
      jdbc.execute("alter table llm." + parts[0] + (enabled ? " enable" : " disable") + " trigger " + parts[1]);
    }
  }

  private static double percentile(List<Double> sorted, double quantile) {
    if (sorted.isEmpty()) {
      return 0;
    }
    return sorted.get(Math.min(sorted.size() - 1, (int) Math.ceil(quantile * sorted.size()) - 1));
  }

  private enum Mode { NONE, TRACKING, MANAGED }

  private record Result(String name, double p50, double p95, double max, int failures) { }
}
