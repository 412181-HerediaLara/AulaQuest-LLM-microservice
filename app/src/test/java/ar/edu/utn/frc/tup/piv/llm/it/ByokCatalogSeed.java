package ar.edu.utn.frc.tup.piv.llm.it;

import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Siembra, como lo hace el ADMIN, los modelos que ofrecen proveedores a la key del alumno: un
 * despliegue de chat con credencial global activa y su marca BYOK (tutor y Ask/Agent). */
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
    UUID credential = jdbc.queryForObject("select credential_id from llm.model_deployments where id = ?", UUID.class,
        deployment);
    jdbc.update("delete from llm.byok_enabled_model where deployment_id = ?", deployment);
    jdbc.update("delete from llm.model_deployments where id = ?", deployment);
    jdbc.update("delete from llm.provider_credentials where id = ?", credential);
  }

  /** Ofrece un modelo de chat habilitado para el tutor y para Ask/Agent.
   * @param jdbc acceso a la base
   * @param admin usuario que figura como autor
   * @param providerKey adaptador
   * @param configuration configuración pública JSON de la credencial
   * @param model modelo
   * @return el despliegue */
  static UUID offer(JdbcTemplate jdbc, UUID admin, String providerKey, String configuration, String model) {
    UUID credential = UUID.randomUUID();
    jdbc.update("insert into llm.provider_credentials (id, provider_key, display_name, public_configuration,"
        + " secret_mask, created_by_user_id, state, scope, secret_source, secret_ref, secret_version,"
        + " course_cohort_id, organization_id) values (?, ?, ?, ?::jsonb, 'x', ?, 'ACTIVE',"
        + " 'GLOBAL'::llm.provider_credential_scope, 'VAULT', ?, 1, null, ?)",
        credential, providerKey, "Sistema " + credential, configuration, admin, "tpi/it/" + credential,
        TestOrganization.ID);
    UUID deployment = UUID.randomUUID();
    jdbc.update("insert into llm.model_deployments (id, credential_id, provider_key, adapter_version, model_id,"
        + " model_version, capabilities, evaluator_state) values (?, ?, ?, '1', ?, 'v1', '{}'::jsonb, 'CANDIDATE')",
        deployment, credential, providerKey, model);
    jdbc.update("insert into llm.byok_enabled_model(organization_id, deployment_id, tutor_enabled, code_agent_enabled,"
        + " updated_by, updated_at, accepted_for_assisted_levels, accepted_by, accepted_at)"
        + " values (?, ?, false, true, ?, ?, true, ?, ?)", TestOrganization.ID, deployment, admin,
        Timestamp.from(Instant.now()), admin, Timestamp.from(Instant.now()));
    return deployment;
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
