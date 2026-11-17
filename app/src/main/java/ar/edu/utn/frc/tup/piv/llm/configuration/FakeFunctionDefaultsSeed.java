package ar.edu.utn.frc.tup.piv.llm.configuration;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.EncryptedSecretService;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.provider.fake.FakeProviderAdapter;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Asigna el proveedor {@code fake} a TUTOR y EVALUATOR la primera vez que el
 * servicio arranca sin nada configurado, para que se pueda integrar y probar
 * el circuito completo antes de tener un proveedor real. Nunca pisa una
 * asignación ya existente: si alguien ya configuró una función (con `fake` o
 * con un proveedor real), este seed no hace nada por esa función. */
@Component
@Profile({"dev", "test"})
@ConditionalOnProperty(prefix = "llm.provider.fake", name = "enabled", havingValue = "true")
public class FakeFunctionDefaultsSeed implements ApplicationRunner {
  /** Identidad sintética usada como autor de las filas sembradas por este
   * seed (no corresponde a ningún usuario real). */
  private static final UUID SEED_ACTOR = UUID.fromString("00000000-0000-0000-0000-000000000000");

  /** Nombre visible de la credencial fake sembrada. */
  private static final String CREDENTIAL_DISPLAY_NAME = "Fake (modo de prueba, sembrado)";

  /** Acceso JDBC usado para crear la credencial y el deployment fake, por
   * fuera de los flujos de administración (que exigen secretos reales). */
  private final JdbcTemplate jdbc;

  /** Asignación de modelo por función; nunca se sobrescribe si ya existe. */
  private final FunctionModelConfigRepository configs;

  /** Cifra el secreto (vacío) de la credencial fake sembrada. */
  private final EncryptedSecretService crypto;

  /** Contexto donde se fija la organización de lo sembrado. */
  private final OrganizationScopeContext organizations;

  /** Organización de lo sembrado: {@code DEV_ORGANIZATION_ID}, sin default. */
  private final UUID organizationId;

  /** @param jdbcParam acceso JDBC a la base propia del servicio.
   * @param configsParam asignación de modelo por función.
   * @param cryptoParam cifrado de secretos de credenciales.
   * @param organizationsParam contexto de organización.
   * @param organizationIdParam organización dueña de lo sembrado. */
  public FakeFunctionDefaultsSeed(
      JdbcTemplate jdbcParam,
      FunctionModelConfigRepository configsParam,
      EncryptedSecretService cryptoParam,
      OrganizationScopeContext organizationsParam,
      @Value("${DEV_ORGANIZATION_ID}") UUID organizationIdParam) {
    this.jdbc = jdbcParam;
    this.configs = configsParam;
    this.crypto = cryptoParam;
    this.organizations = organizationsParam;
    this.organizationId = organizationIdParam;
  }

  /** Siembra, de forma idempotente, la asignación fake de TUTOR, EVALUATOR y
   * AGENT (que desde V276 no hereda del tutor) si todavía no tienen ninguna.
   * @param args argumentos de arranque de la aplicación (no se usan). */
  @Override
  public void run(ApplicationArguments args) {
    seedIfMissing(ModelFunction.TUTOR, FakeProviderAdapter.TUTOR_MODEL_ID);
    seedIfMissing(ModelFunction.EVALUATOR, FakeProviderAdapter.EVALUATOR_MODEL_ID);
    seedIfMissing(ModelFunction.AGENT, FakeProviderAdapter.TUTOR_MODEL_ID);
  }

  /** Asigna el modelo fake a la función de {@code DEV_ORGANIZATION_ID} solo si
   * esa organización no tiene ninguna asignación.
   * @param function función a sembrar.
   * @param modelId modelo fake que se le asigna. */
  void seedIfMissing(ModelFunction function, String modelId) {
    try (var ignored = organizations.bindOrganization(organizationId)) {
      if (configs.find(function).isPresent()) {
        return;
      }
      UUID deploymentId = fakeDeploymentId(fakeCredentialId(), modelId);
      var actor = new CallerIdentity("llm-service", SEED_ACTOR, "fake-defaults-seed", null);
      configs.upsert(function, deploymentId, actor);
    }
  }

  private UUID fakeCredentialId() {
    return jdbc
        .query(
            "select id from llm.provider_credentials where provider_key=? and state='ACTIVE'"
                + " and scope='GLOBAL' and organization_id=? limit 1",
            (rs, rowNum) -> rs.getObject(1, UUID.class),
            FakeProviderAdapter.PROVIDER_KEY,
            organizationId)
        .stream()
        .findFirst()
        .orElseGet(this::createFakeCredential);
  }

  private UUID createFakeCredential() {
    UUID id = UUID.randomUUID();
    var encrypted = crypto.encrypt("{}");
    jdbc.update(
        "insert into llm.provider_credentials"
            + "(id,provider_key,display_name,public_configuration,encrypted_secrets,secret_nonce,"
            + "secret_mask,created_by_user_id,organization_id)"
            + " values(?,?,?,cast(? as jsonb),?,?,?,?,?)",
        id,
        FakeProviderAdapter.PROVIDER_KEY,
        CREDENTIAL_DISPLAY_NAME,
        "{}",
        encrypted.value(),
        encrypted.nonce(),
        "sin secretos",
        SEED_ACTOR,
        organizationId);
    return id;
  }

  private UUID fakeDeploymentId(UUID credentialId, String modelId) {
    return jdbc
        .query(
            "select id from llm.model_deployments where credential_id=? and model_id=? limit 1",
            (rs, rowNum) -> rs.getObject(1, UUID.class),
            credentialId,
            modelId)
        .stream()
        .findFirst()
        .orElseGet(() -> createFakeDeployment(credentialId, modelId));
  }

  private UUID createFakeDeployment(UUID credentialId, String modelId) {
    UUID id = UUID.randomUUID();
    jdbc.update(
        "insert into llm.model_deployments"
            + "(id,credential_id,provider_key,adapter_version,model_id,model_version,capabilities)"
            + " values(?,?,?,?,?,?,cast(? as jsonb))",
        id,
        credentialId,
        FakeProviderAdapter.PROVIDER_KEY,
        "1",
        modelId,
        "1",
        "{}");
    return id;
  }
}
