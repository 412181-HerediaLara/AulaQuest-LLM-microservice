package ar.edu.utn.frc.tup.piv.llm.it;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** Upgrade real desde el esquema integrado de Picco; incluye V302 del catálogo BYOK, sin repair ni out-of-order. */
class GatewayEconomicUpgradeIT {
  @ParameterizedTest
  @CsvSource({
      "152,153;154;156;157;158;159;160;161;163;164;165;166;167;169;170;171;172;175;176;177;178;179;180;181;182;183;184;185;186;187;188;189;190;191;192;193;194;195;196;197;198;199;200;201;202;203;204;205;206;207;208;209;210;211;212;213;214;215;217;218;219;220;221;222;223;225;234;235;236;244;248;249;250;251;252;253;254;255;256;258;259;260;261;262;263;264;265;266;267;270;271;272;273;274;276;277;278;279;280;281;282;286;288;289;290;291;292;293;294;295;300;301;302;303;304;305;306;307;308;309;310;311;312;313;314;315;316;317;318;319;320;321;322;323;324;325;326;327;328;329;330;331;332;333;334;335",
      "154,156;157;158;159;160;161;163;164;165;166;167;169;170;171;172;175;176;177;178;179;180;181;182;183;184;185;186;187;188;189;190;191;192;193;194;195;196;197;198;199;200;201;202;203;204;205;206;207;208;209;210;211;212;213;214;215;217;218;219;220;221;222;223;225;234;235;236;244;248;249;250;251;252;253;254;255;256;258;259;260;261;262;263;264;265;266;267;270;271;272;273;274;276;277;278;279;280;281;282;286;288;289;290;291;292;293;294;295;300;301;302;303;304;305;306;307;308;309;310;311;312;313;314;315;316;317;318;319;320;321;322;323;324;325;326;327;328;329;330;331;332;333;334;335",
      "156,157;158;159;160;161;163;164;165;166;167;169;170;171;172;175;176;177;178;179;180;181;182;183;184;185;186;187;188;189;190;191;192;193;194;195;196;197;198;199;200;201;202;203;204;205;206;207;208;209;210;211;212;213;214;215;217;218;219;220;221;222;223;225;234;235;236;244;248;249;250;251;252;253;254;255;256;258;259;260;261;262;263;264;265;266;267;270;271;272;273;274;276;277;278;279;280;281;282;286;288;289;290;291;292;293;294;295;300;301;302;303;304;305;306;307;308;309;310;311;312;313;314;315;316;317;318;319;320;321;322;323;324;325;326;327;328;329;330;331;332;333;334;335",
      "161,163;164;165;166;167;169;170;171;172;175;176;177;178;179;180;181;182;183;184;185;186;187;188;189;190;191;192;193;194;195;196;197;198;199;200;201;202;203;204;205;206;207;208;209;210;211;212;213;214;215;217;218;219;220;221;222;223;225;234;235;236;244;248;249;250;251;252;253;254;255;256;258;259;260;261;262;263;264;265;266;267;270;271;272;273;274;276;277;278;279;280;281;282;286;288;289;290;291;292;293;294;295;300;301;302;303;304;305;306;307;308;309;310;311;312;313;314;315;316;317;318;319;320;321;322;323;324;325;326;327;328;329;330;331;332;333;334;335",
      "163,164;165;166;167;169;170;171;172;175;176;177;178;179;180;181;182;183;184;185;186;187;188;189;190;191;192;193;194;195;196;197;198;199;200;201;202;203;204;205;206;207;208;209;210;211;212;213;214;215;217;218;219;220;221;222;223;225;234;235;236;244;248;249;250;251;252;253;254;255;256;258;259;260;261;262;263;264;265;266;267;270;271;272;273;274;276;277;278;279;280;281;282;286;288;289;290;291;292;293;294;295;300;301;302;303;304;305;306;307;308;309;310;311;312;313;314;315;316;317;318;319;320;321;322;323;324;325;326;327;328;329;330;331;332;333;334;335",
      "164,165;166;167;169;170;171;172;175;176;177;178;179;180;181;182;183;184;185;186;187;188;189;190;191;192;193;194;195;196;197;198;199;200;201;202;203;204;205;206;207;208;209;210;211;212;213;214;215;217;218;219;220;221;222;223;225;234;235;236;244;248;249;250;251;252;253;254;255;256;258;259;260;261;262;263;264;265;266;267;270;271;272;273;274;276;277;278;279;280;281;282;286;288;289;290;291;292;293;294;295;300;301;302;303;304;305;306;307;308;309;310;311;312;313;314;315;316;317;318;319;320;321;322;323;324;325;326;327;328;329;330;331;332;333;334;335",
      "165,166;167;169;170;171;172;175;176;177;178;179;180;181;182;183;184;185;186;187;188;189;190;191;192;193;194;195;196;197;198;199;200;201;202;203;204;205;206;207;208;209;210;211;212;213;214;215;217;218;219;220;221;222;223;225;234;235;236;244;248;249;250;251;252;253;254;255;256;258;259;260;261;262;263;264;265;266;267;270;271;272;273;274;276;277;278;279;280;281;282;286;288;289;290;291;292;293;294;295;300;301;302;303;304;305;306;307;308;309;310;311;312;313;314;315;316;317;318;319;320;321;322;323;324;325;326;327;328;329;330;331;332;333;334;335",
      // Base que aplicó V175 (PR #265) antes de que V176/V177 existieran: prod en el server 2.
      "175,176;177;178;179;180;181;182;183;184;185;186;187;188;189;190;191;192;193;194;195;196;197;198;199;200;201;202;203;204;205;206;207;208;209;210;211;212;213;214;215;217;218;219;220;221;222;223;225;234;235;236;244;248;249;250;251;252;253;254;255;256;258;259;260;261;262;263;264;265;266;267;270;271;272;273;274;276;277;278;279;280;281;282;286;288;289;290;291;292;293;294;295;300;301;302;303;304;305;306;307;308;309;310;311;312;313;314;315;316;317;318;319;320;321;322;323;324;325;326;327;328;329;330;331;332;333;334;335",
      "181,182;183;184;185;186;187;188;189;190;191;192;193;194;195;196;197;198;199;200;201;202;203;204;205;206;207;208;209;210;211;212;213;214;215;217;218;219;220;221;222;223;225;234;235;236;244;248;249;250;251;252;253;254;255;256;258;259;260;261;262;263;264;265;266;267;270;271;272;273;274;276;277;278;279;280;281;282;286;288;289;290;291;292;293;294;295;300;301;302;303;304;305;306;307;308;309;310;311;312;313;314;315;316;317;318;319;320;321;322;323;324;325;326;327;328;329;330;331;332;333;334;335",
      "183,184;185;186;187;188;189;190;191;192;193;194;195;196;197;198;199;200;201;202;203;204;205;206;207;208;209;210;211;212;213;214;215;217;218;219;220;221;222;223;225;234;235;236;244;248;249;250;251;252;253;254;255;256;258;259;260;261;262;263;264;265;266;267;270;271;272;273;274;276;277;278;279;280;281;282;286;288;289;290;291;292;293;294;295;300;301;302;303;304;305;306;307;308;309;310;311;312;313;314;315;316;317;318;319;320;321;322;323;324;325;326;327;328;329;330;331;332;333;334;335",
      // Bases que ya aplicaron V235, V236 o todo lo anterior: faltan Mercado, BYOK y las rutas de ayuda (V256), las imágenes del manual (V258) y los modos por función (V259 a V265), las excepciones por curso (V266), la espera al proveedor de la inferencia (V267), BYOK con cualquier proveedor (V270) y el cuaderno del alumno (V271 a V274 y V279 a V282) y el índice léxico por idioma (V286) y el corrector de prácticos (V288 a V290).
      "235,236;244;248;249;250;251;252;253;254;255;256;258;259;260;261;262;263;264;265;266;267;270;271;272;273;274;276;277;278;279;280;281;282;286;288;289;290;291;292;293;294;295;300;301;302;303;304;305;306;307;308;309;310;311;312;313;314;315;316;317;318;319;320;321;322;323;324;325;326;327;328;329;330;331;332;333;334;335",
      "236,244;248;249;250;251;252;253;254;255;256;258;259;260;261;262;263;264;265;266;267;270;271;272;273;274;276;277;278;279;280;281;282;286;288;289;290;291;292;293;294;295;300;301;302;303;304;305;306;307;308;309;310;311;312;313;314;315;316;317;318;319;320;321;322;323;324;325;326;327;328;329;330;331;332;333;334;335",
      "255,256;258;259;260;261;262;263;264;265;266;267;270;271;272;273;274;276;277;278;279;280;281;282;286;288;289;290;291;292;293;294;295;300;301;302;303;304;305;306;307;308;309;310;311;312;313;314;315;316;317;318;319;320;321;322;323;324;325;326;327;328;329;330;331;332;333;334;335"})
  void upgradeFromIntegratedBaselinesPreservesHistoryAndAddsProviderCostMode(String baselineVersion, String expectedVersions) {
    try (var database = new PostgreSQLContainer<>(DockerImageName.parse("pgvector/pgvector:pg16")
        .asCompatibleSubstituteFor("postgres"))) {
      database.start();
      var baseline = Flyway.configure()
        .placeholders(java.util.Map.of("existing_data_organization_id", "a0000000-0000-4000-8000-000000000001")).dataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword())
          .schemas("llm").defaultSchema("llm").createSchemas(true).target(baselineVersion).load();
      baseline.migrate();
      assertEquals(baselineVersion, baseline.info().current().getVersion().toString());
      var jdbc = new JdbcTemplate(new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword()));
      var history = jdbc.queryForList("select version,checksum from llm.flyway_schema_history order by installed_rank");
      var lastRank = jdbc.queryForObject("select max(installed_rank) from llm.flyway_schema_history", Integer.class);
      int oldCapacity = Integer.parseInt(baselineVersion) < 157 ? 128 : 200;
      assertEquals(java.util.List.of(oldCapacity, oldCapacity), jdbc.queryForList("select character_maximum_length"
          + " from information_schema.columns where table_schema = 'llm' and column_name = 'request_id'"
          + " and table_name in ('ai_call_log','gateway_economic_operations') order by table_name", Integer.class));
      UUID id = UUID.randomUUID();
      jdbc.update("insert into llm.ai_call_log(id,occurred_at,function_key,provider,model,input_tokens,output_tokens,cost_usd,"
          + "latency_ms,outcome,attempts,request_id) values (?,clock_timestamp(),'TUTOR','synthetic','model',0,0,0,0,'OK',1,?)",
          id, "a".repeat(128));
      var combined = Flyway.configure()
        .placeholders(java.util.Map.of("existing_data_organization_id", "a0000000-0000-4000-8000-000000000001")).dataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword())
          .schemas("llm").defaultSchema("llm").load();
      assertFalse(combined.getConfiguration().isOutOfOrder());
      List<String> expected = List.of(expectedVersions.split(";"));
      assertEquals(expected, Arrays.stream(combined.info().pending()).map(info -> info.getVersion().toString()).toList());
      assertEquals(expected.size(), combined.migrate().migrationsExecuted);
      combined.validate();
      assertEquals("335", combined.info().current().getVersion().toString());
      // V204 los crea NOT VALID, V206 construye el índice y V207 valida los CHECK.
      assertEquals(List.of(true, true), jdbc.queryForList("select convalidated from pg_constraint"
          + " where conname in ('student_ai_allocation_source_check','student_ai_allocation_actor')"
          + " order by conname", Boolean.class));
      assertEquals(Boolean.TRUE, jdbc.queryForObject("select i.indisvalid from pg_index i join pg_class c"
          + " on c.oid = i.indexrelid where c.relname = 'credit_market_allocation_once'", Boolean.class));
      assertEquals(2, jdbc.queryForObject("select count(*) from information_schema.columns where table_schema = 'llm'"
          + " and table_name = 'rag_chunks' and column_name in ('reindex_claim_token','reindex_claim_until')", Integer.class));
      assertEquals(expected, jdbc.queryForList("select version from llm.flyway_schema_history"
          + " where installed_rank > ? order by installed_rank", String.class, lastRank));
      assertEquals(0, jdbc.queryForObject("select count(*) from llm.gateway_economic_entries", Integer.class));
      assertEquals(1, jdbc.queryForObject("select count(*) from information_schema.columns where table_schema = 'llm'"
          + " and table_name = 'gateway_economic_operations' and column_name = 'settlement_mode'", Integer.class));
      assertEquals(3, jdbc.queryForObject("select count(*) from information_schema.columns where table_schema = 'llm'"
          + " and table_name = 'rag_material_documents' and column_name in ('file_name','unit','topic')", Integer.class));
      assertEquals(history, jdbc.queryForList("select version,checksum from llm.flyway_schema_history"
          + " where installed_rank <= ? order by installed_rank", lastRank));
      assertEquals(java.util.List.of("153", "154", "156", "157", "158", "159", "160"), jdbc.queryForList(
          "select version from llm.flyway_schema_history where version in ('153','154','156','157','158','159','160')"
              + " order by installed_rank", String.class));
      assertTrue(jdbc.queryForObject("select exists(select 1 from pg_constraint"
          + " where conrelid = 'llm.rag_chunks'::regclass and conname = 'rag_chunks_page_type_not_blank')", Boolean.class));
      assertEquals(200, jdbc.queryForObject("select character_maximum_length from information_schema.columns"
          + " where table_schema = 'llm' and table_name = 'rag_benchmark_runs' and column_name = 'idempotency_key'", Integer.class));
      assertTrue(jdbc.queryForObject("select indisunique from pg_index"
          + " where indexrelid = 'llm.rag_benchmark_runs_idempotency_key_idx'::regclass", Boolean.class));
      assertEquals("a".repeat(128), jdbc.queryForObject("select request_id from llm.ai_call_log where id = ?", String.class, id));
      assertEquals(java.util.List.of(200, 200), jdbc.queryForList("select character_maximum_length"
          + " from information_schema.columns where table_schema = 'llm' and column_name = 'request_id'"
          + " and table_name in ('ai_call_log','gateway_economic_operations') order by table_name", Integer.class));
      jdbc.update("update llm.ai_call_log set request_id = ? where id = ?", "b".repeat(200), id);
      assertEquals("b".repeat(200), jdbc.queryForObject("select request_id from llm.ai_call_log where id = ?", String.class, id));
      assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
          () -> jdbc.update("update llm.ai_call_log set request_id = ? where id = ?", "c".repeat(201), id));
    }
  }

  @Test
  void upgradeFromOriginalV140PreservesHistoryAndLegacyMentionWithoutInventingFingerprint() {
    try (var database = new PostgreSQLContainer<>(DockerImageName.parse("pgvector/pgvector:pg16")
        .asCompatibleSubstituteFor("postgres"))) {
      database.start();
      var baseline = Flyway.configure()
        .placeholders(java.util.Map.of("existing_data_organization_id", "a0000000-0000-4000-8000-000000000001")).dataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword())
          .schemas("llm").defaultSchema("llm").target("140").load();
      baseline.migrate();
      var jdbc = new JdbcTemplate(new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword()));
      var history = jdbc.queryForList("select version,checksum from llm.flyway_schema_history order by installed_rank");
      int lastRank = jdbc.queryForObject("select max(installed_rank) from llm.flyway_schema_history", Integer.class);
      jdbc.update("insert into llm.agent_mentions(message_id,course_cohort_id,thread_id,outcome,mention_text)"
          + " values ('synthetic-legacy',?,'thread','abstained','original')", UUID.randomUUID());
      var upgraded = Flyway.configure()
        .placeholders(java.util.Map.of("existing_data_organization_id", "a0000000-0000-4000-8000-000000000001")).dataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword())
          .schemas("llm").defaultSchema("llm").load();
      upgraded.migrate();
      upgraded.validate();
      assertEquals(history, jdbc.queryForList("select version,checksum from llm.flyway_schema_history"
          + " where installed_rank <= ? order by installed_rank", lastRank));
      var legacy = jdbc.queryForMap("select mention_text,request_fingerprint,processing_token,economic_error_code"
          + " from llm.agent_mentions where message_id = 'synthetic-legacy'");
      assertEquals("original", legacy.get("mention_text"));
      assertTrue(legacy.entrySet().stream().filter(entry -> !"mention_text".equals(entry.getKey())).allMatch(entry -> entry.getValue() == null));
    }
  }

  @Test
  void upgradeFromDevelopPreservesCredentialCourseSelectionLegacyRowsAndChecksums() {
    try (var database = new PostgreSQLContainer<>(DockerImageName.parse("pgvector/pgvector:pg16")
        .asCompatibleSubstituteFor("postgres"))) {
      database.start();
      var baseline = Flyway.configure()
        .placeholders(java.util.Map.of("existing_data_organization_id", "a0000000-0000-4000-8000-000000000001")).dataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword())
          .schemas("llm").defaultSchema("llm").createSchemas(true).target("145").load();
      baseline.migrate();
      var jdbc = new JdbcTemplate(new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword()));
      UUID course = UUID.randomUUID();
      UUID credential = UUID.randomUUID();
      UUID deployment = UUID.randomUUID();
      UUID adapter = UUID.randomUUID();
      UUID legacy = UUID.randomUUID();
      jdbc.update("insert into llm.provider_credentials(id,provider_key,display_name,secret_mask,created_by_user_id,"
          + "scope,course_cohort_id,secret_source,secret_ref,secret_version)"
          + " values (?,'openai','synthetic','mask',?,'COURSE',?,'VAULT','synthetic/reference',1)",
          credential, UUID.randomUUID(), course);
      jdbc.update("insert into llm.model_adapters(id,provider,created_by_user_id) values (?,'synthetic-upgrade',?)",
          adapter, UUID.randomUUID());
      jdbc.update("insert into llm.model_deployments(id,adapter_id,model_id,model_version,credential_id,provider_key)"
          + " values (?,?,'synthetic-model','1',?,'openai')", deployment, adapter, credential);
      jdbc.update("insert into llm.course_function_model_config(course_cohort_id,function,model_deployment_id)"
          + " values (?,'tutor',?)", course, deployment);
      jdbc.update("insert into llm.ai_call_log(id,occurred_at,function_key,provider,model,input_tokens,output_tokens,"
          + "cost_usd,latency_ms,outcome,attempts,credential_id,credential_scope)"
          + " values (?,clock_timestamp(),'TUTOR','openai','synthetic-model',1,2,0.1,3,'OK',1,?,'COURSE')", legacy, credential);
      var history = jdbc.queryForList("select version,checksum from llm.flyway_schema_history where version in ('138','139','140','141','142','145') order by version");
      var expected = Map.of("credential_id", credential, "credential_scope", "COURSE", "input_tokens", 1,
          "output_tokens", 2, "cost_usd", new java.math.BigDecimal("0.10000000"));

      var combined = Flyway.configure()
        .placeholders(java.util.Map.of("existing_data_organization_id", "a0000000-0000-4000-8000-000000000001")).dataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword())
          .schemas("llm").defaultSchema("llm").load();
      // V146-V148 (economía durable), V149-V152 (keys por curso, #205), V153-V154 (auditoría RAG EP-09),
      // V156 (origen rules del tutor sin IA, #209), V157 (capacidad de request_id), V158-V160 (dedup RAG)
      // V161 (prioridad de re-moderación), V163 (DEFERRED_NO_AI), V164 (metadata RAG), V165 (costo por intento),
      // V169 (moderación social asignable), V170 (función PRACTICAL_GRADER), V171 (trabajos del asistente),
      // V172 (prompt detallado aprobado), V175 (activación de la key personal por curso),
      // V176 (operaciones de inferencia), V177 (bolsa del práctico), V178 (authoring durable),
      // V179 (lugar de la mención del agente), V180 (sección del material),
      // V181 (modelo propio del corrector), V182 (saldo por key), V183 (orden de los movimientos),
      // V184 (funciones AGENT y GENERATOR por curso), V185 (claims de reindexado RAG),
      // V186-V189 (repositorio, key personal y moderación), V190 (evidencia de retiro RAG)
      // V192-V197 (alcance de organización), V198 (tipos de trabajo de la rúbrica asistida) y V199 (backfill RAG por organización).
      // V200 (distribución de un pedido de generación) y V201-V207 (economía de Créditos, ADR-031).
      // V208 (decisión de cada curso sobre la calibración institucional), V209 (huella del pedido de una corrida)
      // V210 (uploaded_by de la ingesta RAG), V211 (paquete fijo de Mercado), V212 (chat 1 a 1 del agente),
      // V213 (REQUEST_TOO_LARGE y model_deployments.max_request_tokens) V214 (tipo de origen SECTION) V215 (nombre único solo entre golden sets vigentes), V217 (marca del prompt docente en la corrida) V218 (modelos y fondos por organización), V219 (avisos de cambio de evaluador) V220 (manuales de ayuda y chat) V225 (asistente por niveles), V234 (resolución de retenciones EXPOSED), V235 (función CODE_AGENT), V236 (acción del filtro del asistente), V244 (disposiciones de Mercado), V248 a V255 (BYOK y asistente) V256 (rutas de pantalla del centro de ayuda) y V258 (imágenes y detalle de pasos de los manuales de ayuda). V259 a V265 (modos por función: política de disponibilidad, retenciones y razón de ruteo ORG_FALLBACK) y V267 (espera al proveedor de la inferencia) y V270 (BYOK con cualquier proveedor) y V286 (índice léxico por idioma) y V288 a V290 (corrector de prácticos).
      List<String> expectedVersions = List.of(
          "146", "147", "148", "149", "150", "151", "152", "153", "154", "156", "157", "158", "159", "160", "161",
          "163", "164", "165", "166", "167", "169", "170", "171", "172", "175", "176", "177", "178", "179", "180",
          "181", "182", "183", "184", "185", "186", "187", "188", "189", "190", "191", "192", "193", "194", "195",
          "196", "197", "198", "199", "200", "201", "202", "203", "204", "205", "206", "207", "208", "209", "210",
          "211", "212", "213", "214", "215", "217", "218", "219", "220", "221", "222", "223", "225", "234", "235",
          "236", "244", "248", "249", "250", "251", "252", "253", "254", "255", "256", "258", "259", "260", "261",
          "262", "263", "264", "265", "266", "267", "270", "271", "272", "273", "274", "276", "277", "278", "279",
          "280", "281", "282", "286", "288", "289", "290", "291", "292", "293", "294", "295", "300", "301", "302",
          "303", "304", "305", "306", "307", "308", "309", "310", "311", "312", "313", "314", "315", "316", "317",
          "318", "319", "320", "321", "322", "323", "324", "325", "326", "327", "328", "329", "330", "331", "332", "333", "334", "335");
      assertEquals(expectedVersions, Arrays.stream(combined.info().pending()).map(info -> info.getVersion().toString()).toList());
      assertEquals(expectedVersions.size(), combined.migrate().migrationsExecuted);
      combined.validate();

      assertEquals(history, jdbc.queryForList("select version,checksum from llm.flyway_schema_history where version in ('138','139','140','141','142','145') order by version"));
      var row = jdbc.queryForMap("select credential_id,credential_scope::text,input_tokens,output_tokens,cost_usd"
          + " from llm.ai_call_log where id = ?", legacy);
      assertEquals(expected, row);
      assertEquals("LEGACY", jdbc.queryForObject("select attempt_state from llm.ai_call_log where id = ?", String.class, legacy));
      assertEquals(deployment, jdbc.queryForObject("select model_deployment_id from llm.course_function_model_config"
          + " where course_cohort_id = ? and function = 'tutor'", UUID.class, course));
      assertEquals("VAULT", jdbc.queryForObject("select secret_source::text from llm.provider_credentials where id = ?", String.class, credential));
      assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
          () -> jdbc.update("update llm.provider_credentials set scope = 'GLOBAL' where id = ?", credential));
      assertTrue(combined.info().pending().length == 0);
    }
  }
}
