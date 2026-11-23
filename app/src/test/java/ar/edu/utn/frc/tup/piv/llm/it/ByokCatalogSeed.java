package ar.edu.utn.frc.tup.piv.llm.it;

import ar.edu.utn.frc.tup.piv.llm.application.studentkey.ByokProviderId;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Siembra, como lo hace el ADMIN, los modelos que ofrecen proveedores a la key del alumno: un
 * despliegue de chat del catálogo BYOK y su marca (tutor y Ask/Agent). */
final class ByokCatalogSeed {
  private ByokCatalogSeed() { }

  /** Ofrece OpenAI oficial y Gemini a los alumnos de la organización de los tests.
   * @param jdbc acceso a la base
   * @param admin usuario que figura como autor */
  static void openAiAndGemini(JdbcTemplate jdbc, UUID admin) {
    offer(jdbc, admin, "gemini", "{}", "gemini-2.5-flash");
    offer(jdbc, admin, "openai-compatible", "{\"baseUrl\":\"https://api.openai.com/v1\"}", "gpt-4.1-mini");
  }

  /** Ofrece OpenAI oficial: sin él el proveedor `openai` no está admitido en la organización.
   * @param jdbc acceso a la base
   * @param admin usuario que figura como autor
   * @return el despliegue ofrecido */
  static UUID openAi(JdbcTemplate jdbc, UUID admin) {
    return offer(jdbc, admin, "openai-compatible", "{\"baseUrl\":\"https://api.openai.com/v1\"}", "gpt-4.1-mini");
  }

  /** Retira un modelo ofrecido con {@link #offer}.
   * @param jdbc acceso a la base
   * @param deployment despliegue a retirar */
  static void withdraw(JdbcTemplate jdbc, UUID deployment) {
    jdbc.update("delete from llm.byok_enabled_model where deployment_id = ?", deployment);
    jdbc.update("delete from llm.model_deployments where id = ?", deployment);
    dropEmptyProviders(jdbc);
  }

  /** Borra los proveedores del catálogo sin modelos, para que un test no deje proveedores admitidos a los demás.
   * @param jdbc acceso a la base */
  static void dropEmptyProviders(JdbcTemplate jdbc) {
    jdbc.update("delete from llm.byok_provider p where not exists"
        + " (select 1 from llm.model_deployments d where d.byok_provider_id = p.id)");
  }

  /** Ofrece un modelo de chat del catálogo BYOK de la organización, habilitado para Ask/Agent y aceptado.
   * @param jdbc acceso a la base
   * @param admin usuario que figura como autor
   * @param providerKey adaptador
   * @param configuration configuración JSON con {@code baseUrl} (solo OpenAI-compatible)
   * @param model modelo
   * @return el despliegue */
  static UUID offer(JdbcTemplate jdbc, UUID admin, String providerKey, String configuration, String model) {
    UUID deployment = catalogModel(jdbc, admin, TestOrganization.ID, null, providerKey, configuration, model);
    jdbc.update("insert into llm.byok_enabled_model(organization_id, deployment_id, tutor_enabled, code_agent_enabled,"
        + " updated_by, updated_at, accepted_for_assisted_levels, accepted_by, accepted_at)"
        + " values (?, ?, false, true, ?, ?, true, ?, ?)", TestOrganization.ID, deployment, admin,
        Timestamp.from(Instant.now()), admin, Timestamp.from(Instant.now()));
    return deployment;
  }

  /** Siembra un modelo en el catálogo BYOK (proveedor vigente del alcance y despliegue sin credencial), sin marca.
   * @param jdbc acceso a la base
   * @param admin usuario que figura como autor
   * @param organization organización dueña
   * @param course curso del catálogo, o {@code null} para el de la organización
   * @param providerKey adaptador
   * @param configuration configuración JSON con {@code baseUrl} (solo OpenAI-compatible)
   * @param model modelo
   * @return el despliegue */
  static UUID catalogModel(JdbcTemplate jdbc, UUID admin, UUID organization, UUID course, String providerKey,
      String configuration, String model) {
    UUID deployment = UUID.randomUUID();
    catalogModel(jdbc, deployment, admin, organization, course, providerKey, configuration, model);
    return deployment;
  }

  /** Igual que {@link #catalogModel(JdbcTemplate, UUID, UUID, UUID, String, String, String)} con id de despliegue
   * elegido; el catálogo exige https, así que una URL http de prueba se guarda con https (el id público no cambia).
   * @param jdbc acceso a la base
   * @param deployment id del despliegue
   * @param admin usuario que figura como autor
   * @param organization organización dueña
   * @param course curso del catálogo, o {@code null}
   * @param providerKey adaptador
   * @param configuration configuración JSON con {@code baseUrl}
   * @param model modelo */
  static void catalogModel(JdbcTemplate jdbc, UUID deployment, UUID admin, UUID organization, UUID course,
      String providerKey, String configuration, String model) {
    String baseUrl = baseUrl(providerKey, configuration);
    String provider = ByokProviderId.of(providerKey, baseUrl);
    UUID providerRow = jdbc.query("select id from llm.byok_provider where organization_id = ? and provider = ?"
        + " and removed_at is null and course_cohort_id is not distinct from ?::uuid",
        (rs, row) -> rs.getObject(1, UUID.class), organization, provider, course).stream().findFirst()
        .orElseGet(() -> {
          UUID id = UUID.randomUUID();
          jdbc.update("insert into llm.byok_provider (id, organization_id, course_cohort_id, provider, label,"
              + " base_url, created_by, created_at) values (?, ?, ?, ?, ?, ?, ?, now())", id, organization, course,
              provider, ByokProviderId.label(providerKey, baseUrl),
              baseUrl == null ? "https://" + provider : baseUrl.replaceFirst("^http://", "https://"), admin);
          return id;
        });
    jdbc.update("insert into llm.model_deployments (id, provider_key, adapter_version, model_id, model_version,"
        + " capabilities, evaluator_state, organization_id, byok_provider_id, byok_course_cohort_id)"
        + " values (?, ?, '1', ?, 'v1', '{}'::jsonb, 'CANDIDATE', ?, ?, ?)", deployment, providerKey, model,
        organization, providerRow, course);
  }

  /** Siembra un modelo de las credenciales de la organización: ya no es BYOK y no debe verse ni aceptarse.
   * @param jdbc acceso a la base
   * @param admin usuario que figura como autor
   * @param organization organización dueña de la credencial
   * @param providerKey adaptador
   * @param configuration configuración pública JSON de la credencial
   * @param model modelo
   * @return el despliegue de la credencial */
  static UUID credentialModel(JdbcTemplate jdbc, UUID admin, UUID organization, String providerKey,
      String configuration, String model) {
    UUID credential = UUID.randomUUID();
    jdbc.update("insert into llm.provider_credentials (id, provider_key, display_name, public_configuration,"
        + " secret_mask, created_by_user_id, state, scope, secret_source, secret_ref, secret_version,"
        + " course_cohort_id, organization_id) values (?, ?, ?, ?::jsonb, 'x', ?, 'ACTIVE',"
        + " 'GLOBAL'::llm.provider_credential_scope, 'VAULT', ?, 1, null, ?)",
        credential, providerKey, "Sistema " + credential, configuration, admin, "tpi/it/" + credential, organization);
    UUID deployment = UUID.randomUUID();
    jdbc.update("insert into llm.model_deployments (id, credential_id, provider_key, adapter_version, model_id,"
        + " model_version, capabilities, evaluator_state) values (?, ?, ?, '1', ?, 'v1', '{}'::jsonb, 'CANDIDATE')",
        deployment, credential, providerKey, model);
    return deployment;
  }

  private static String baseUrl(String providerKey, String configuration) {
    if (!ByokProviderId.OPENAI_COMPATIBLE.equals(providerKey)) {
      return null;
    }
    java.util.regex.Matcher url = java.util.regex.Pattern.compile("\"baseUrl\"\\s*:\\s*\"([^\"]+)\"")
        .matcher(configuration);
    return url.find() ? url.group(1) : null;
  }

  /** Prende las keys de alumnos de la organización del test.
   * @param jdbc acceso a la base
   * @param organizationId organización */
  static void enableStudentKeys(JdbcTemplate jdbc, UUID organizationId) {
    jdbc.update("INSERT INTO llm.student_key_settings (organization_id, enabled, updated_at)"
        + " VALUES (?, true, now()) ON CONFLICT (organization_id) DO UPDATE SET enabled = true,"
        + " disabled_reason = NULL", organizationId);
  }
}
