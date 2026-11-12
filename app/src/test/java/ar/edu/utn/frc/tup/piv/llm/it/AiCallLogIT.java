package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.model.AiCallEntry;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiCallLogPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiModelPricePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudgetRestorer;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

/** HU N (Fase 1 de consumo de IA) con Postgres real (V82): registro persistente sin texto, costo exacto,
 * precios por modelo y reconstrucción de contadores tras un reinicio. */
@DisplayName("HU N — Registro persistente de llamadas de IA")
class AiCallLogIT extends AbstractIntegrationIT {

  private static final UUID COURSE = UUID.fromString("c0a80101-0000-4000-8000-000000000001");
  private static final UUID USER = UUID.fromString("7b1d6c1e-4d7a-4f4e-9a55-0c2f1d3b8a10");

  @Autowired AiCallLogPort callLog;
  @Autowired AiModelPricePort prices;
  @Autowired GatewayUsageLog usageLog;

  @BeforeEach
  void clean() {
    jdbc.update("delete from llm.ai_call_log");
    jdbc.update("delete from llm.ai_model_price");
    // La llamada con curso toma la organización del curso (V196): los topes van por organización.
    ownCourse(COURSE);
  }

  private static AiCallEntry entry(
      ModelFunction function, AiCallAttribution attribution, String outcome, BigDecimal cost) {
    return new AiCallEntry(
        Instant.now(),
        new AiCallEntry.Call(function, "acme", "m1"),
        attribution,
        attribution.courseCohortId() == null ? null : Boolean.TRUE,
        new AiCallEntry.Measure(675, 85, cost, 120L, outcome, 1),
        new AiCallEntry.Trace("req-1", "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01"));
  }

  @Test
  @DisplayName("The prompt-cache hit of a call is stored when the provider reported it")
  void cachedTokensAreStoredWhenReported() {
    var attribution = new AiCallAttribution(AiCallDomain.ASSISTANT, COURSE, USER);
    callLog.save(new AiCallEntry(Instant.now(), new AiCallEntry.Call(ModelFunction.TUTOR, "acme", "m1"), attribution,
        Boolean.TRUE, new AiCallEntry.Measure(675, 85, BigDecimal.ONE, 120L, "OK", 1, 600),
        new AiCallEntry.Trace("req-2", null)));
    callLog.save(entry(ModelFunction.TUTOR, attribution, "OK", BigDecimal.ONE));

    var rows = jdbc.queryForList("select domain, cached_tokens from llm.ai_call_log order by cached_tokens nulls last");
    assertThat(rows).hasSize(2);
    assertThat(rows.get(0).get("domain")).isEqualTo("assistant");
    assertThat(rows.get(0).get("cached_tokens")).isEqualTo(600);
    assertThat(rows.get(1).get("cached_tokens")).isNull();
  }

  @Test
  @DisplayName("Escenario 1: una llamada del tutor queda con dominio, curso, alumno y costo exacto")
  void tutorCallIsStoredWithAttributionAndExactCost() {
    callLog.save(
        entry(
            ModelFunction.TUTOR,
            new AiCallAttribution(AiCallDomain.TUTOR, COURSE, USER),
            "OK",
            new BigDecimal("0.00045600")));

    Map<String, Object> row = jdbc.queryForMap("select * from llm.ai_call_log");
    assertThat(row.get("domain")).isEqualTo("tutor");
    assertThat(row.get("course_cohort_id")).isEqualTo(COURSE);
    assertThat(row.get("user_id")).isEqualTo(USER);
    assertThat(row.get("course_ai_enabled")).isEqualTo(true);
    assertThat((BigDecimal) row.get("cost_usd")).isEqualByComparingTo("0.000456");
    assertThat(row.get("function_key")).isEqualTo("TUTOR");
    assertThat(row.get("request_id")).isEqualTo("req-1");
  }

  @Test
  @DisplayName("Escenario 3: sin dominio ni curso ni usuario se registra igual como unattributed")
  void callWithoutAttributionIsStoredAsUnattributed() {
    callLog.save(entry(ModelFunction.MODERATOR, AiCallAttribution.NONE, "OK", BigDecimal.ZERO));

    Map<String, Object> row = jdbc.queryForMap("select * from llm.ai_call_log");
    assertThat(row.get("domain")).isEqualTo("unattributed");
    assertThat(row.get("course_cohort_id")).isNull();
    assertThat(row.get("user_id")).isNull();
    assertThat(row.get("course_ai_enabled")).isNull();
  }

  @Test
  @DisplayName("CA8: la base rechaza un dominio fuera de la lista cerrada sin dejar registro a medias")
  void databaseRejectsDomainOutsideTheClosedList() {
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "insert into llm.ai_call_log (occurred_at, function_key, provider, model, domain,"
                        + " input_tokens, output_tokens, cost_usd, latency_ms, outcome, attempts)"
                        + " values (now(), 'TUTOR', 'acme', 'm1', 'crypto_mining', 1, 1, 0, 1, 'OK', 1)"))
        .isInstanceOf(DataIntegrityViolationException.class);

    assertThat(jdbc.queryForObject("select count(*) from llm.ai_call_log", Integer.class)).isZero();
  }

  @Test
  @DisplayName("CA6: la tabla de registro no tiene ninguna columna que pueda guardar el texto de un pedido")
  void tableHasNoColumnForPromptOrResponseText() {
    List<String> columns =
        jdbc.queryForList(
            "select column_name from information_schema.columns"
                + " where table_schema = 'llm' and table_name = 'ai_call_log'",
            String.class);

    assertThat(columns).isNotEmpty();
    assertThat(columns)
        .noneMatch(
            name ->
                name.contains("prompt")
                    || name.contains("response")
                    || name.contains("content")
                    || name.contains("text")
                    || name.contains("message"));
  }

  @Test
  @DisplayName("CA4: el precio por modelo se lee de la tabla y rige desde su fecha de vigencia")
  void modelPriceComesFromTableAndRespectsEffectiveDate() {
    Instant now = Instant.now();
    jdbc.update(
        "insert into llm.ai_model_price (provider, model, usd_per_1k_input, usd_per_1k_output,"
            + " effective_from) values ('acme', 'm1', 0.001, 0.003, ?)",
        java.sql.Timestamp.from(now.minus(1, ChronoUnit.DAYS)));
    jdbc.update(
        "insert into llm.ai_model_price (provider, model, usd_per_1k_input, usd_per_1k_output,"
            + " effective_from) values ('acme', 'm1', 0.010, 0.030, ?)",
        java.sql.Timestamp.from(now.plus(1, ChronoUnit.DAYS)));

    var current = prices.findEffective("acme", "m1", now);

    assertThat(current).isPresent();
    assertThat(current.get().usdPer1kInput()).isEqualByComparingTo("0.001");
    assertThat(current.get().usdPer1kOutput()).isEqualByComparingTo("0.003");
    assertThat(prices.findEffective("acme", "otro", now)).isEmpty();
    assertThat(prices.findEffective("acme", "m1", now.minus(2, ChronoUnit.DAYS))).isEmpty();
  }

  @Test
  void verifiedPriceScriptIsRepeatableAndAuditsOnlyCurrentlyEffectivePrices() throws Exception {
    Path script = Path.of("..", "scripts", "sql", "ai-model-price-verificados.sql");
    for (String model : List.of("current", "future-only", "no-price")) {
      jdbc.update("insert into llm.ai_call_log (occurred_at,function_key,provider,model,domain,"
          + "input_tokens,output_tokens,cost_usd,latency_ms,outcome,attempts)"
          + " values (now(),'EMBEDDING','acme',?,'rag',1,0,0,1,'OK',1)", model);
    }
    jdbc.update("insert into llm.ai_model_price(provider,model,usd_per_1k_input,usd_per_1k_output,"
        + "effective_from) values ('acme','current',0.001,0.003,now() - interval '1 day'),"
        + "('acme','current',0.01,0.03,now() + interval '1 day'),"
        + "('acme','future-only',0.01,0.03,now() + interval '1 day')");
    var populator = new ResourceDatabasePopulator(new FileSystemResource(script));
    populator.execute(jdbc.getDataSource());
    populator.execute(jdbc.getDataSource());

    // Sin fijar cuántas tarifas trae el script: la segunda corrida no falla contra el índice único
    // (ON CONFLICT DO NOTHING), carga sus tarifas y no toca las del test.
    assertThat(jdbc.queryForObject("select count(*) from llm.ai_model_price where provider='acme'",
        Integer.class)).isEqualTo(3);
    assertThat(jdbc.queryForObject("select count(*) from llm.ai_model_price where provider<>'acme'",
        Integer.class)).isPositive();
    assertThat(jdbc.queryForObject("select count(*) from llm.ai_model_price where provider='gemini'",
        Integer.class)).isZero();
    // T09: el safeguard deja de caer en PROVIDER_FALLBACK en chat, lotes y cola.
    for (String key : List.of("groq-moderation", "groq-moderation-batch", "groq-moderation-queue")) {
      var safeguard = prices.findEffective(key, "openai/gpt-oss-safeguard-20b", Instant.now())
          .orElseThrow();
      assertThat(safeguard.usdPer1kInput()).isEqualByComparingTo("0.000075");
      assertThat(safeguard.usdPer1kOutput()).isEqualByComparingTo("0.000300");
    }
    assertThat(prices.findEffective("acme", "current", Instant.now()).orElseThrow().usdPer1kInput())
        .isEqualByComparingTo("0.001");
    assertThat(prices.findEffective("acme", "future-only", Instant.now())).isEmpty();
    String sql = Files.readString(script);
    String audit = sql.substring(sql.lastIndexOf("SELECT DISTINCT"));
    assertThat(jdbc.query(audit, (rs, row) -> rs.getString("model")))
        .containsExactly("future-only", "no-price");

    // DO NOTHING no reemplaza una tarifa administrada con la misma clave/vigencia.
    jdbc.update("update llm.ai_model_price set usd_per_1k_input=0.123456"
        + " where provider='openai-compatible' and model='openai/gpt-oss-120b'");
    populator.execute(jdbc.getDataSource());
    assertThat(prices.findEffective("openai-compatible", "openai/gpt-oss-120b", Instant.now())
        .orElseThrow().usdPer1kInput()).isEqualByComparingTo("0.123456");
  }

  @Test
  @DisplayName("Escenario 2: tras un reinicio los contadores del día se reconstruyen desde la base")
  void restartRebuildsDailyCountersFromPersistedCalls() {
    var attribution = new AiCallAttribution(AiCallDomain.TUTOR, COURSE, USER);
    for (int i = 0; i < 3; i++) {
      usageLog.record(
          new GatewayUsageLog.CallOutcome(
              new GatewayUsageLog.CallIdentity(ModelFunction.TUTOR, "openai-compatible", "m1"),
              new GatewayUsageLog.CallMetrics(50L, GatewayUsageLog.Outcome.OK, 1000, 0, 1)),
          attribution);
    }
    usageLog.record(
        new GatewayUsageLog.CallOutcome(
            new GatewayUsageLog.CallIdentity(ModelFunction.TUTOR, "openai-compatible", "m1"),
            new GatewayUsageLog.CallMetrics(50L, GatewayUsageLog.Outcome.PROVIDER_ERROR, 1000, 0, 1)),
        attribution);

    var restarted = new GatewayBudget(new ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudgetProperties(), organizationScope);
    new GatewayBudgetRestorer(restarted, callLog).run(null);

    var tutor = restarted.snapshot(ModelFunction.TUTOR);
    assertThat(tutor.calls()).isEqualTo(3);
    assertThat(tutor.costUsd()).isEqualByComparingTo("0.0018");
    assertThat(restarted.snapshot(ModelFunction.EVALUATOR).calls()).isZero();
  }

  @Test
  @DisplayName("N5: se reconstruye también el TIMEOUT que descontó del presupuesto, y no el resto")
  void restartRebuildsChargedTimeoutsButNotUnchargedFailures() {
    var attribution = new AiCallAttribution(AiCallDomain.TUTOR, COURSE, USER);
    callLog.save(entry(ModelFunction.TUTOR, attribution, "OK", new BigDecimal("0.00010000")));
    callLog.save(entry(ModelFunction.TUTOR, attribution, "TIMEOUT", new BigDecimal("0.00020000")));
    callLog.save(entry(ModelFunction.TUTOR, attribution, "TIMEOUT", BigDecimal.ZERO));
    callLog.save(entry(ModelFunction.TUTOR, attribution, "PROVIDER_ERROR", BigDecimal.ZERO));

    var restarted = new GatewayBudget(new ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudgetProperties(), organizationScope);
    new GatewayBudgetRestorer(restarted, callLog).run(null);

    var tutor = restarted.snapshot(ModelFunction.TUTOR);
    assertThat(tutor.calls()).isEqualTo(2);
    assertThat(tutor.costUsd()).isEqualByComparingTo("0.0003");
  }

  @Test
  void restartExcludesPersonalAndLocalCallsWithoutDeletingPhysicalEvidence() {
    var attribution = new AiCallAttribution(AiCallDomain.TUTOR, COURSE, USER);
    callLog.save(entry(ModelFunction.TUTOR, attribution, "OK", new BigDecimal("0.10")));
    callLog.save(entry(ModelFunction.EVALUATOR, attribution, "VALID", new BigDecimal("0.20")));
    jdbc.update("update llm.ai_call_log set credential_scope='COURSE' where function_key='TUTOR'");
    jdbc.update("update llm.ai_call_log set credential_scope='GLOBAL' where function_key='EVALUATOR'");
    jdbc.update("insert into llm.ai_call_log (occurred_at,function_key,provider,model,domain,credential_scope,"
        + "input_tokens,output_tokens,cost_usd,latency_ms,outcome,attempts) values"
        + " (now(),'TUTOR','acme','personal','tutor','USER',1,1,9,1,'VALID',1),"
        + " (now(),'EMBEDDING','ONNX-LOCAL','local','rag','GLOBAL',1,0,0,1,'OK',1)");
    var before = new GatewayBudget(new ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudgetProperties(), organizationScope);
    before.record(ModelFunction.TUTOR, new BigDecimal("0.10"));
    before.record(ModelFunction.EVALUATOR, new BigDecimal("0.20"));
    ar.edu.utn.frc.tup.piv.llm.application.service.gateway.PersonalKeyCall.with(() -> {
      before.record(ModelFunction.TUTOR, new BigDecimal("9"));
      return null;
    });
    var restarted = new GatewayBudget(new ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudgetProperties(), organizationScope);
    new GatewayBudgetRestorer(restarted, callLog).run(null);
    new GatewayBudgetRestorer(restarted, callLog).run(null);

    for (var function : ModelFunction.values()) {
      assertThat(restarted.snapshot(function).calls()).isEqualTo(before.snapshot(function).calls());
      assertThat(restarted.snapshot(function).costUsd()).isEqualByComparingTo(before.snapshot(function).costUsd());
    }
    assertThat(jdbc.queryForObject("select count(*) from llm.ai_call_log", Integer.class)).isEqualTo(4);
  }

  @Test
  void restartUsesKnownOwnershipForLegacyRowsAndNeverInventsAnOwnerForUnknownUsage() {
    UUID personal = UUID.randomUUID();
    var encrypted = crypto.encrypt("{}");
    jdbc.update("insert into llm.provider_credentials(id,provider_key,display_name,public_configuration,"
        + "encrypted_secrets,secret_nonce,secret_mask,created_by_user_id,state,scope,owner_user_id,organization_id)"
        + " values (?,'fake',?,'{}'::jsonb,?,?,'synthetic',?,'ACTIVE','USER',?,'a0000000-0000-4000-8000-000000000001'::uuid)",
        personal, "synthetic-" + personal, encrypted.value(), encrypted.nonce(), TEACHER, TEACHER);
    jdbc.update("insert into llm.ai_call_log(occurred_at,function_key,provider,model,domain,credential_id,"
        + "input_tokens,output_tokens,cost_usd,latency_ms,outcome,attempts)"
        + " values (now(),'TUTOR','fake','legacy-personal','tutor',?,1,1,9,1,'OK',1)", personal);
    jdbc.update("insert into llm.ai_call_log(organization_id,occurred_at,function_key,provider,model,domain,"
        + "input_tokens,output_tokens,cost_usd,latency_ms,outcome,attempts)"
        + " values ('a0000000-0000-4000-8000-000000000001'::uuid,now(),'TUTOR','acme','unknown-price','unattributed',null,null,null,1,'VALID',1),"
        + "('a0000000-0000-4000-8000-000000000001'::uuid,date_trunc('day',now() at time zone 'UTC') at time zone 'UTC' - interval '1 second',"
        + "'TUTOR','acme','yesterday','tutor',1,1,2,1,'OK',1)");
    var restarted = new GatewayBudget(new ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudgetProperties(), organizationScope);
    new GatewayBudgetRestorer(restarted, callLog).run(null);
    assertThat(restarted.snapshot(ModelFunction.TUTOR).calls()).isEqualTo(1);
    assertThat(restarted.snapshot(ModelFunction.TUTOR).costUsd()).isZero();
    assertThat(jdbc.queryForObject("select count(*) from llm.ai_call_log", Integer.class)).isEqualTo(3);
  }

  @Test
  @DisplayName("N1: las consultas por día, por curso y por dominio pueden usar sus índices")
  void dailyCourseAndDomainQueriesCanUseTheirIndexes() {
    // Datos variados (30 cursos, 5 dominios, 60 días) para que los índices sean selectivos.
    jdbc.update(
        "insert into llm.ai_call_log (occurred_at, function_key, provider, model, domain,"
            + " course_cohort_id, input_tokens, output_tokens, cost_usd, latency_ms, outcome, attempts)"
            + " select now() - (g % 60) * interval '1 day', 'TUTOR', 'acme', 'm1',"
            + " (array['tutor','agent','evaluator','rag','moderation'])[1 + g % 5],"
            + " ('c0a80101-0000-4000-8000-' || lpad((g % 30)::text, 12, '0'))::uuid,"
            + " 1, 1, 0.0001, 1, 'OK', 1 from generate_series(1, 6000) g");
    jdbc.execute("analyze llm.ai_call_log");

    var plans =
        jdbc.execute(
            (java.sql.Connection con) -> {
              try (var st = con.createStatement()) {
                st.execute("set enable_seqscan = off");
                return List.of(
                    explain(st, "occurred_at >= now() - interval '1 day'"),
                    explain(st, "course_cohort_id = 'c0a80101-0000-4000-8000-000000000007'"
                        + " and occurred_at >= now() - interval '1 day'"),
                    explain(st, "domain = 'tutor' and occurred_at >= now() - interval '1 day'"));
              }
            });

    assertThat(plans).allSatisfy(plan -> assertThat(plan).contains("Index Scan").doesNotContain("Seq Scan"));
    assertThat(plans.get(1)).contains("ai_call_log_course_time_idx");
  }

  private static String explain(java.sql.Statement st, String where) throws java.sql.SQLException {
    var plan = new StringBuilder();
    try (var rs = st.executeQuery("explain select * from llm.ai_call_log where " + where)) {
      while (rs.next()) {
        plan.append(rs.getString(1)).append('\n');
      }
    }
    return plan.toString();
  }

  @Test
  @DisplayName("El GatewayUsageLog del contexto persiste cada llamada con su traza")
  void springWiredUsageLogPersistsEachCall() {
    usageLog.record(
        new GatewayUsageLog.CallOutcome(
            new GatewayUsageLog.CallIdentity(ModelFunction.EVALUATOR, "fake", "m1"),
            new GatewayUsageLog.CallMetrics(10L, GatewayUsageLog.Outcome.OK, 5, 5, 1)));

    assertThat(jdbc.queryForObject("select count(*) from llm.ai_call_log where function_key = 'EVALUATOR'",
            Integer.class))
        .isEqualTo(1);
  }
}
