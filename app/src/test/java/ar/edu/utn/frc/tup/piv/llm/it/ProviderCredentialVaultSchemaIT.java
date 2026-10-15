package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.EncryptedSecretService;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.StoredCredential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.LocalSecret;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.VaultSecret;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/** V138 (ADR-027): en la base queda la referencia al Vault, nunca la key, y las
 * credenciales tienen alcance global o de un curso. */
class ProviderCredentialVaultSchemaIT extends AbstractIntegrationIT {
  @Autowired private ProviderCredentialRepository repository;
  @Autowired private EncryptedSecretService crypto;
  @Autowired private JdbcTemplate jdbc;

  private static String unique(String name) {
    return name + " " + UUID.randomUUID();
  }

  private StoredCredential inVault(String name, UUID course) {
    UUID id = UUID.randomUUID();
    return new StoredCredential(
        new CredentialIdentity(id, "openai-compatible", name), course,
        Map.of("baseUrl", "https://api.groq.com/openai/v1"),
        new VaultSecret("tpi/g03/llm-providers/global/" + id, 1), "gsk_••••a91F");
  }

  @Test
  void aVaultCredentialStoresOnlyItsReferenceVersionAndMask() {
    var saved = repository.create(inVault(unique("Groq"), null), TEACHER);

    assertThat(saved.secretHandle()).isEqualTo(new VaultSecret("tpi/g03/llm-providers/global/" + saved.id(), 1));
    assertThat(saved.encryptedSecrets()).isNull();
    assertThat(saved.mask()).isEqualTo("gsk_••••a91F");
    assertThat(saved.courseCohortId()).isNull();
    assertThat(jdbc.queryForObject(
            "select scope::text from llm.provider_credentials where id=?", String.class, saved.id()))
        .isEqualTo("GLOBAL");
  }

  @Test
  void aLocalCredentialMovesToTheVaultOnceAndLosesItsCiphertext() {
    var encrypted = crypto.encrypt("{\"apiKey\":\"legado\"}");
    var local =
        repository.create(
            new ProviderCredentialRepository.NewCredential(
                "openai-compatible", unique("Legado"), Map.of("baseUrl", "https://api.groq.com/openai/v1"),
                encrypted, "•••• configurada"),
            TEACHER);
    assertThat(local.secretHandle()).isInstanceOf(LocalSecret.class);
    assertThat(repository.localSecretCredentialIds()).contains(local.id());

    var vault = new VaultSecret("tpi/g03/llm-providers/global/" + local.id(), 1);
    assertThat(repository.moveSecretToVault(local.id(), vault)).isTrue();
    assertThat(repository.moveSecretToVault(local.id(), vault)).isFalse();

    var moved = repository.get(local.id()).orElseThrow();
    assertThat(moved.secretHandle()).isEqualTo(vault);
    assertThat(moved.encryptedSecrets()).isNull();
    assertThat(repository.localSecretCredentialIds()).doesNotContain(local.id());
  }

  @Test
  void aCourseCredentialKeepsItsCourse() {
    UUID course = UUID.randomUUID();
    var ofCourse = repository.create(inVault(unique("Groq del curso"), course), TEACHER);

    assertThat(ofCourse.courseCohortId()).isEqualTo(course);
    assertThat(jdbc.queryForObject(
            "select scope::text from llm.provider_credentials where id=?", String.class, ofCourse.id()))
        .isEqualTo("COURSE");
  }

  @Test
  void theSchemaRejectsAVaultCredentialWithoutReferenceOrACourseWithoutCourse() {
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "insert into llm.provider_credentials(id,provider_key,display_name,secret_mask,"
                        + "created_by_user_id,secret_source) values(?,?,?,?,?,'VAULT')",
                    UUID.randomUUID(), "fake", unique("Sin ref"), "x", TEACHER))
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "insert into llm.provider_credentials(id,provider_key,display_name,secret_mask,"
                        + "created_by_user_id,secret_source,secret_ref,secret_version,scope)"
                        + " values(?,?,?,?,?,'VAULT','p',1,'COURSE')",
                    UUID.randomUUID(), "fake", unique("Sin curso"), "x", TEACHER))
        .isInstanceOf(DataIntegrityViolationException.class);
  }
}
