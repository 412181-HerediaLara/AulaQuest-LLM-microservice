package ar.edu.utn.frc.tup.piv.llm.adapter.out.vault;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.exception.SecretStoreUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.SecretSlot;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.VaultSecret;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;
import org.testcontainers.vault.VaultContainer;

/** ADR-027 contra un Vault real (la versión de la plataforma) con el AppRole g03 y la
 * misma política team-g03: escribe, lee, versiona y borra solo dentro de su espacio. */
@Testcontainers
class VaultSecretStoreIT {
  private static final String ROOT = "it-root";

  @Container
  private static final VaultContainer<?> VAULT =
      new VaultContainer<>("hashicorp/vault:2.1.1")
          .withVaultToken(ROOT)
          .withCopyFileToContainer(MountableFile.forHostPath("../labs/infra/vault/team-g03.hcl"), "/tmp/team-g03.hcl")
          .withInitCommand(
              "auth enable approle",
              "policy write team-g03 /tmp/team-g03.hcl",
              "write auth/approle/role/g03 token_policies=team-g03 token_ttl=1h token_max_ttl=4h secret_id_ttl=0");

  @TempDir
  static Path auth;

  private static VaultClientConfiguration.VaultSession session;

  @BeforeAll
  static void login() throws Exception {
    Files.writeString(auth.resolve("role_id"), vault("read -field=role_id auth/approle/role/g03/role-id"));
    Files.writeString(auth.resolve("secret_id"), vault("write -f -field=secret_id auth/approle/role/g03/secret-id"));
    session =
        new VaultClientConfiguration()
            .vaultSession(
                VAULT.getHttpHostAddress(), "", auth.resolve("role_id").toString(),
                auth.resolve("secret_id").toString());
  }

  @AfterAll
  static void logout() {
    session.close();
  }

  private static String vault(String command) throws Exception {
    var result =
        VAULT.execInContainer(
            "sh", "-c", "VAULT_ADDR=http://127.0.0.1:8200 VAULT_TOKEN=" + ROOT + " vault " + command);
    assertThat(result.getExitCode()).as(result.getStderr()).isZero();
    return result.getStdout().trim();
  }

  private static VaultSecretStore store(String prefix) {
    return new VaultClientConfiguration()
        .vaultSecretStore(session, "secret", prefix, Duration.ofMinutes(5));
  }

  @Test
  void writesReadsRotatesAndDeletesInsideTheTeamSpace() {
    var store = store("tpi/g03/llm-providers");
    UUID id = UUID.randomUUID();
    var slot = new SecretSlot(id, null);

    var first = (VaultSecret) store.store(slot, Map.of("apiKey", "gsk_primera"));
    var second = (VaultSecret) store.store(slot, Map.of("apiKey", "gsk_segunda"));

    assertThat(first.path()).isEqualTo("tpi/g03/llm-providers/global/" + id);
    assertThat(second.version()).isEqualTo(first.version() + 1);
    var fresh = store("tpi/g03/llm-providers");
    assertThat(fresh.resolve(first)).containsExactly(Map.entry("apiKey", "gsk_primera"));
    assertThat(fresh.resolve(second)).containsExactly(Map.entry("apiKey", "gsk_segunda"));
    assertThat(fresh.reachable()).isTrue();

    fresh.destroy(second);

    assertThatThrownBy(() -> store("tpi/g03/llm-providers").resolve(second)).isInstanceOf(RuntimeException.class);
  }

  @Test
  void aCourseKeyLivesUnderItsCourse() {
    var store = store("tpi/g03/llm-providers");
    UUID course = UUID.randomUUID();

    var handle = (VaultSecret) store.store(new SecretSlot(UUID.randomUUID(), course), Map.of("apiKey", "k"));

    assertThat(handle.path()).startsWith("tpi/g03/llm-providers/courses/" + course + "/");
    assertThat(store("tpi/g03/llm-providers").resolve(handle)).containsEntry("apiKey", "k");
  }

  @Test
  void thePolicyForbidsWritingOutsideTheTeamSpace() {
    var outside = store("tpi/g04/llm-providers");

    assertThatThrownBy(() -> outside.store(new SecretSlot(UUID.randomUUID(), null), Map.of("apiKey", "k")))
        .isInstanceOf(SecretStoreUnavailableException.class);
  }
}
