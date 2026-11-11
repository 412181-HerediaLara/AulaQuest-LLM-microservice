package ar.edu.utn.frc.tup.piv.llm.it;

import static java.util.Map.entry;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** Every table of the {@code llm} schema either carries {@code organization_id} or
 * is listed here with its reason: a pending PR, the parent it inherits from
 * ({@code requireViaParent}) or why it stays global. A new table never lands
 * silently, and an entry that gains the column or disappears fails too. */
class TableOrganizationCoverageIT extends AbstractIntegrationIT {

  private static final String PR3 = "PR 3, punto 1: columna propia (institucional)";
  private static final String PR4 = "PR 4, punto 1: columna propia (políticas)";
  private static final String VIA_CREDENTIAL = "Hereda de provider_credentials";
  private static final String VIA_DEPLOYMENT = "Hereda de model_deployments -> provider_credentials";
  private static final String VIA_CALIBRATION_RUN = "Hereda de calibration_runs";
  private static final String VIA_CALIBRATION_DRAFT = "Hereda de calibration_drafts";
  private static final String VIA_REQUIRED_RESOURCE = "Hereda de calibration_required_resources";
  private static final String VIA_OVERLAY = "Hereda de challenge_calibration_overlays";
  private static final String VIA_DEFERRED = "Hereda de deferred_evaluations";
  private static final String VIA_SKILL = "Hereda de evaluator_skills (PR 3)";
  private static final String VIA_ECONOMIC_ACCOUNT = "Hereda de gateway_economic_accounts";
  private static final String VIA_GOLDEN_FAMILY = "Hereda de golden_set_families (PR 3)";
  private static final String VIA_RUBRIC_FAMILY = "Hereda de rubric_families (PR 3)";
  private static final String VIA_INCIDENT = "Hereda de moderation_incidents";
  private static final String VIA_GOLDEN_VERSION = "Hereda de moderation_golden_versions (PR 4)";
  private static final String VIA_PUBLISHED = "Hereda de published_evaluations";
  private static final String VIA_CREDIT_COHORT =
      "Hereda del curso: V201 la ata por (id, course_cohort_id) a credit_economy_cohorts, que tiene organization_id";
  private static final String VIA_COURSE_ORGANIZATION =
      "Hereda del curso: se filtra por llm.course_organizations (course_id -> organization_id)";
  /** Parent named by a "Hereda de a -> b" reason; the last table of the chain counts. */
  private static final Pattern INHERITS = Pattern.compile("^Hereda de ([a-z_]+(?: -> [a-z_]+)*)");
  private static final String GLOBAL ="Global (M12): no es dato de ninguna organización";

  private static final Map<String, String> WITHOUT_ORGANIZATION = Map.ofEntries(
      // A. Columna propia pendiente
      entry("institutional_calibration_profiles", PR3),
      entry("evaluator_skills", PR3),
      entry("evaluator_skill_catalog_tags", PR3),
      entry("course_institutional_adoption", PR3),
      entry("rag_support_settings", PR4),
      entry("deferred_evaluation_policies", PR4),
      entry("moderation_policy_versions", PR4),
      entry("moderation_policy_activations", PR4),
      entry("moderation_retention_policies", PR4),
      entry("moderation_golden_versions", PR4),
      entry("moderation_corpus_cases", PR4),
      entry("moderation_corpus_audit", PR4),
      entry("agent_chat_messages", PR4),
      // B. Heredan de su padre
      entry("help_manual_chunks", "Hereda de help_manuals"),
      entry("help_chat_messages", "Hereda de help_chat_sessions"),
      // C. Decididas en el PR 2, punto 1
      entry("credit_lots", VIA_CREDIT_COHORT),
      entry("credit_postings", VIA_CREDIT_COHORT),
      entry("course_evaluator_change_notices", VIA_COURSE_ORGANIZATION),
      entry("idempotency_requests",
          "Clave (operación, servicio, usuario delegado, UUID de idempotencia) elegida por quien llama; no lleva datos de otra organización"),
      entry("kafka_consumed_events", "event_id es un UUID único global: no colisiona entre organizaciones"),
      entry("event_dead_letter", "Registro técnico de mensajes inválidos, que pueden no traer organización"),
      entry("calibration_required_resource_sync_batches",
          "PR 3: lote de sincronización del snapshot de Desafíos, sin datos de organización en la fila"),
      entry("moderation_provider_responses",
          "Caché del score de un clasificador por hash de contenido y configuración: no guarda texto, organización ni key"),
      entry("llm_usage_records", VIA_DEPLOYMENT),
      entry("pending_evaluations", "Hereda de challenge_calibration_assignments"),
      // D. Heredan del padre (requireViaParent)
      entry("model_deployments", VIA_CREDENTIAL),
      entry("credential_economic_availability", VIA_CREDENTIAL),
      entry("model_deployment_fingerprint_observations", VIA_DEPLOYMENT),
      entry("calibration_case_results", VIA_CALIBRATION_RUN),
      entry("calibration_run_artifacts", VIA_CALIBRATION_RUN),
      entry("calibration_skill_snapshots", VIA_CALIBRATION_RUN),
      entry("calibration_subcriterion_metrics", VIA_CALIBRATION_RUN),
      entry("calibration_draft_resources", VIA_CALIBRATION_DRAFT),
      entry("calibration_draft_skills", VIA_CALIBRATION_DRAFT),
      entry("calibration_required_resource_activity", VIA_REQUIRED_RESOURCE),
      entry("calibration_rebase_conflicts", VIA_OVERLAY),
      entry("challenge_calibration_overlay_skills", VIA_OVERLAY),
      entry("deferred_evaluation_failures", VIA_DEFERRED),
      entry("deferred_evaluation_resumptions", VIA_DEFERRED),
      entry("evaluator_skill_artifacts", VIA_SKILL),
      entry("evaluator_skill_favorites", VIA_SKILL),
      entry("evaluator_skill_tags", VIA_SKILL),
      entry("evaluator_skill_versions", VIA_SKILL),
      entry("evaluator_skill_version_favorites", VIA_SKILL),
      entry("evaluator_skill_version_state_history", VIA_SKILL),
      entry("evaluator_skill_version_tags", VIA_SKILL),
      entry("evaluator_skill_favorite_visibility_history", VIA_SKILL),
      entry("evaluator_skill_replacements", VIA_SKILL),
      entry("gateway_economic_requests", VIA_ECONOMIC_ACCOUNT),
      entry("gateway_economic_operations", VIA_ECONOMIC_ACCOUNT),
      entry("gateway_economic_events", VIA_ECONOMIC_ACCOUNT),
      entry("gateway_economic_entries", VIA_ECONOMIC_ACCOUNT),
      entry("gateway_economic_attempt_balances", VIA_ECONOMIC_ACCOUNT),
      entry("gateway_economic_initializations", VIA_ECONOMIC_ACCOUNT),
      entry("golden_set_versions", VIA_GOLDEN_FAMILY),
      entry("golden_set_cases", VIA_GOLDEN_FAMILY),
      entry("golden_set_case_subcriterion_references", VIA_GOLDEN_FAMILY),
      entry("golden_set_derivations", VIA_GOLDEN_FAMILY),
      entry("rubric_version_v2", VIA_RUBRIC_FAMILY),
      entry("rubric_dimension_v2", VIA_RUBRIC_FAMILY),
      entry("rubric_custom_dimensions", VIA_RUBRIC_FAMILY),
      entry("rubric_subcriteria", VIA_RUBRIC_FAMILY),
      entry("messages", "Hereda de conversations"),
      entry("moderation_appeals", VIA_INCIDENT),
      entry("moderation_resolutions", VIA_INCIDENT),
      entry("moderation_exam_results", VIA_GOLDEN_VERSION),
      entry("moderation_golden_version_cases", VIA_GOLDEN_VERSION),
      entry("published_evaluation_dimensions", VIA_PUBLISHED),
      entry("published_evaluation_justifications", VIA_PUBLISHED),
      entry("published_evaluation_transcripts", VIA_PUBLISHED),
      entry("rag_chunks", "Hereda de rag_documents"),
      entry("rag_benchmark_case_results", "Hereda de rag_benchmark_runs"),
      entry("shadow_case_results", "Hereda de shadow_runs"),
      entry("import_rows", "Hereda de import_batches"),
      entry("authoring_changesets", "Hereda de authoring_requests"),
      // E. Globales
      entry("ai_model_price", GLOBAL),
      entry("model_adapters", GLOBAL),
      entry("legacy_v1_migration_inventory", GLOBAL),
      entry("help_feature_routes", "Rutas de guías de ayuda: alcance plataforma (los manuales son PLATFORM), sin organización"),
      entry("flyway_schema_history", "Historial de Flyway"));

  @Test
  void everyTableHasAnOrganizationOrAReason() {
    var missing = jdbc.queryForList(
        "select t.table_name from information_schema.tables t where t.table_schema='llm'"
            + " and t.table_type='BASE TABLE' and not exists (select 1 from information_schema.columns c"
            + " where c.table_schema='llm' and c.table_name=t.table_name and c.column_name='organization_id')",
        String.class);
    assertThat(missing).containsExactlyInAnyOrderElementsOf(WITHOUT_ORGANIZATION.keySet());
  }

  @Test
  void everyParentATableInheritsFromHasAnOrganization() {
    var parents = WITHOUT_ORGANIZATION.values().stream()
        .map(INHERITS::matcher)
        .filter(Matcher::find)
        .map(matcher -> matcher.group(1).replaceAll(".*-> ", ""))
        .distinct()
        .toList();
    var withColumn = new java.util.HashSet<>(jdbc.queryForList(
        "select table_name from information_schema.columns where table_schema='llm'"
            + " and column_name='organization_id'", String.class));
    WITHOUT_ORGANIZATION.forEach((table, reason) -> {
      if (reason.startsWith("PR ")) {
        withColumn.add(table);
      }
    });
    assertThat(parents).as("padre sin organization_id ni PR que se la agregue").isNotEmpty()
        .allSatisfy(parent -> assertThat(withColumn).as(parent).contains(parent));
  }
}
