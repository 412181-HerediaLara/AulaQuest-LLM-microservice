package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.model.AiCallEntry;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiCallLogPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiConsumptionQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PhysicalAttemptPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallCostCalculator;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallLogWriter;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayProperties;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.LogicalOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** El consumo sin curso queda en la organización que le corresponde, con los dos escritores de
 * {@code ai_call_log}: la de la key con la que se llamó o, sin ella, la del contexto capturado. */
class CourselessCallOrganizationIT extends AbstractIntegrationIT {

  private static final String TRACEPARENT = "00-12345678901234567890123456789012-1234567890123456-01";
  private static final AiCallAttribution PLATFORM = new AiCallAttribution(AiCallDomain.PLATFORM, null, null);

  /** Los dos escritores de la tabla. */
  enum Writer { LEGACY, DURABLE }

  @Autowired AiCallLogPort legacy;
  @Autowired PhysicalAttemptPort durable;
  @Autowired AiConsumptionQueryPort reports;
  @Autowired OrganizationScopeContext organizations;
  @Autowired PlatformTransactionManager transactions;

  // Organizaciones nuevas en cada test: los informes solo pueden contar lo que el test escribe.
  private final UUID keyOwner = UUID.randomUUID();
  private final UUID caller = UUID.randomUUID();
  private final String provider = "org-" + UUID.randomUUID();

  // Los intentos durables no se pueden borrar (V147), y los otros IT de este contenedor
  // vacían la tabla. El ledger escribe con REQUIRES_NEW: un @Transactional no los desharía.
  @AfterEach
  void removeWhatTheGuardKeeps() {
    new TransactionTemplate(transactions).executeWithoutResult(status -> {
      jdbc.execute("set local session_replication_role = replica");
      jdbc.update("delete from llm.gateway_economic_events where attempt_id in"
          + " (select id from llm.ai_call_log where provider = ?)", provider);
      jdbc.update("delete from llm.ai_call_log where provider = ?", provider);
    });
  }

  @ParameterizedTest
  @EnumSource(Writer.class)
  @DisplayName("Con key, la llamada es de la organización de la key y no aparece en la del llamador")
  void aKeyedCallBelongsToTheKeyOrganizationOnly(Writer writer) {
    write(writer, PLATFORM, key("GLOBAL", null, keyOwner), caller);

    assertThat(storedOrganization()).isEqualTo(keyOwner);
    assertThat(reportedCalls(keyOwner)).isEqualTo(1);
    assertThat(reportedCalls(caller)).isZero();
  }

  @ParameterizedTest
  @EnumSource(Writer.class)
  @DisplayName("Un worker sin contexto resuelve la organización por la key")
  void aWorkerWithoutContextResolvesItFromTheKey(Writer writer) {
    write(writer, new AiCallAttribution(AiCallDomain.UNATTRIBUTED, null, null), key("GLOBAL", null, keyOwner), null);

    assertThat(storedOrganization()).isEqualTo(keyOwner);
    assertThat(reportedCalls(keyOwner)).isEqualTo(1);
  }

  @ParameterizedTest
  @EnumSource(Writer.class)
  @DisplayName("Sin key, la llamada es de la organización del contexto")
  void aCallWithoutKeyBelongsToTheContextOrganization(Writer writer) {
    write(writer, PLATFORM, null, caller);

    assertThat(storedOrganization()).isEqualTo(caller);
    assertThat(reportedCalls(caller)).isEqualTo(1);
  }

  @ParameterizedTest
  @EnumSource(Writer.class)
  @DisplayName("Sin key ni contexto queda sin organización y fuera de los informes")
  void withoutKeyOrContextItStaysUnscoped(Writer writer) {
    write(writer, PLATFORM, null, null);

    assertThat(storedOrganization()).isNull();
    assertThat(reportedCalls(keyOwner)).isZero();
    assertThat(reportedCalls(caller)).isZero();
  }

  @ParameterizedTest
  @EnumSource(Writer.class)
  @DisplayName("Una key sin organización (personal, desde V218) tampoco inventa una")
  void aKeyWithoutOrganizationDoesNotInventOne(Writer writer) {
    // Desde una migración posterior solo puede existir sin organización una key que no está activa (p. ej. deshabilitada).
    write(writer, PLATFORM, key("USER", null, null, "DISABLED"), null);

    assertThat(storedOrganization()).isNull();
    assertThat(reportedCalls(keyOwner)).isZero();
  }

  @ParameterizedTest
  @EnumSource(Writer.class)
  @DisplayName("Una key de curso es de la organización dueña del curso")
  void aCourseKeyWithEmptyColumnUsesTheCourseOwner(Writer writer) {
    UUID course = UUID.randomUUID();
    // Desde V218 una key de curso no puede quedar sin organización: el trigger
    // le copia la del dueño del curso al crearla.
    jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)", course, keyOwner);
    UUID key = key("COURSE", course, null);

    write(writer, PLATFORM, key, null);

    assertThat(storedOrganization()).isEqualTo(keyOwner);
  }

  @ParameterizedTest
  @EnumSource(Writer.class)
  @DisplayName("Con curso sin dueño, ni la key ni el contexto lo abren a una organización")
  void anUnownedCourseStaysUnscoped(Writer writer) {
    withoutAutoCourseOwnership("ai_call_log");
    var attribution = new AiCallAttribution(AiCallDomain.TUTOR, UUID.randomUUID(), null);

    write(writer, attribution, key("GLOBAL", null, keyOwner), caller);

    assertThat(storedOrganization()).isNull();
    assertThat(reportedCalls(keyOwner)).isZero();
    assertThat(reportedCalls(caller)).isZero();
  }

  @ParameterizedTest
  @EnumSource(Writer.class)
  @DisplayName("Con curso manda el dueño del curso, no la key ni el contexto")
  void theCourseOwnerWinsOverKeyAndContext(Writer writer) {
    UUID course = UUID.randomUUID();
    UUID courseOwner = UUID.randomUUID();
    jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)", course, courseOwner);

    write(writer, new AiCallAttribution(AiCallDomain.TUTOR, course, null), key("GLOBAL", null, keyOwner), caller);

    assertThat(storedOrganization()).isEqualTo(courseOwner);
  }

  @Test
  @DisplayName("El registro legacy captura el contexto antes de pasar al hilo del escritor")
  void theLegacyLogCapturesTheContextBeforeTheWriterThread() {
    var writer = new AiCallLogWriter(legacy, true, 10);
    var usage = new GatewayUsageLog(null, new AiCallCostCalculator(new GatewayProperties(), null, null),
        writer, null, null, false);
    ReflectionTestUtils.setField(usage, "organizations", organizations);

    try (var ignored = organizations.bindOrganization(caller)) {
      usage.record(new GatewayUsageLog.CallOutcome(
              new GatewayUsageLog.CallIdentity(ModelFunction.EVALUATOR, provider, "m"),
              new GatewayUsageLog.CallMetrics(1, GatewayUsageLog.Outcome.OK, 1, 1, 1)),
          PLATFORM);
    }
    writer.close();

    assertThat(storedOrganization()).isEqualTo(caller);
  }

  private void write(Writer writer, AiCallAttribution attribution, UUID key, UUID context) {
    String request = UUID.randomUUID().toString();
    if (writer == Writer.LEGACY) {
      legacy.save(new AiCallEntry(Instant.now(), new AiCallEntry.Call(ModelFunction.EVALUATOR, provider, "m", key, context),
          attribution, null, new AiCallEntry.Measure(1, 1, BigDecimal.ONE, 1L, "OK", 1),
          new AiCallEntry.Trace(request, TRACEPARENT)));
      return;
    }
    var credential = key == null ? null : new EconomicLedgerPort.CredentialAttribution(key, scopeOf(key));
    durable.prepare(new PhysicalAttemptPort.Request(
        new PhysicalAttemptPort.Operation(UUID.randomUUID(), ModelFunction.EVALUATOR, attribution,
            new LogicalOperation.Trace(request, TRACEPARENT)),
        new EconomicLedgerPort.Attempt(UUID.randomUUID(), 1,
            new EconomicLedgerPort.Target(provider, "m", null, credential), null),
        Instant.now().plus(1, ChronoUnit.MINUTES), context));
  }

  private String scopeOf(UUID key) {
    return jdbc.queryForObject("select scope::text from llm.provider_credentials where id = ?", String.class, key);
  }

  private UUID storedOrganization() {
    return jdbc.queryForObject("select organization_id from llm.ai_call_log where provider = ?", UUID.class, provider);
  }

  private long reportedCalls(UUID organization) {
    LocalDate today = LocalDate.now(ZoneOffset.UTC);
    try (var ignored = organizations.bindOrganization(organization)) {
      return reports.totals(new ConsumptionFilter(today, today, false)).calls();
    }
  }

  private UUID key(String scope, UUID course, UUID organization) {
    return key(scope, course, organization, "ACTIVE");
  }

  private UUID key(String scope, UUID course, UUID organization, String state) {
    UUID id = UUID.randomUUID();
    jdbc.update(
        "insert into llm.provider_credentials (id, provider_key, display_name, public_configuration,"
            + " secret_mask, created_by_user_id, state, scope, secret_source, secret_ref, secret_version,"
            + " course_cohort_id, organization_id, owner_user_id) values (?, 'fake', ?, '{}'::jsonb, 'No necesita clave', ?,"
            + " ?::llm.provider_credential_state, ?::llm.provider_credential_scope, 'VAULT', ?, 1, ?, ?, ?)",
        id, "Key " + id, TEACHER, state, scope, "tpi/g03/llm-providers/it/" + id, course, organization,
        "USER".equals(scope) ? TEACHER : null);
    return id;
  }
}
