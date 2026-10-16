package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.vault.VaultSecretStore;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.LocalSecret;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.SecretSlot;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.VaultSecret;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.env.MockEnvironment;

/** ADR-027 §1: todas las API keys van al Vault; local solo en test y workbench. */
class RoutingSecretStoreTest {
  private static final SecretSlot SLOT = new SecretSlot(UUID.randomUUID(), null);

  private final LocalEncryptedSecretStore local = mock(LocalEncryptedSecretStore.class);
  private final VaultSecretStore vault = mock(VaultSecretStore.class);

  @SuppressWarnings("unchecked")
  private static ObjectProvider<VaultSecretStore> provider(VaultSecretStore value) {
    ObjectProvider<VaultSecretStore> provider = mock(ObjectProvider.class);
    when(provider.getIfAvailable()).thenReturn(value);
    return provider;
  }

  private static MockEnvironment profiles(String... active) {
    var environment = new MockEnvironment();
    environment.setActiveProfiles(active);
    return environment;
  }

  @Test
  void byDefaultEveryNewKeyIsWrittenToTheVault() {
    var store = new RoutingSecretStore(local, provider(vault), "vault", profiles("dev"));
    var written = new VaultSecret("p", 1);
    when(vault.store(SLOT, Map.of("apiKey", "k"))).thenReturn(written);

    assertThat(store.store(SLOT, Map.of("apiKey", "k"))).isEqualTo(written);
    assertThat(store.writesToVault()).isTrue();
    assertThat(store.vaultConfigured()).isTrue();
  }

  @Test
  void theServiceDoesNotStartWithoutAVault() {
    assertThatThrownBy(() -> new RoutingSecretStore(local, provider(null), "vault", profiles("dev")))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("VAULT_ADDR");
  }

  @Test
  void localIsRefusedOutsideTestAndWorkbench() {
    assertThatThrownBy(() -> new RoutingSecretStore(local, provider(vault), "local", profiles("dev")))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("test o workbench");
  }

  @Test
  void localIsAcceptedInTestsAndWritesWithTheMasterKey() {
    var store = new RoutingSecretStore(local, provider(null), "local", profiles("test"));
    var written = new LocalSecret(new byte[] {1}, new byte[] {2});
    when(local.store(any(), any())).thenReturn(written);

    assertThat(store.store(SLOT, Map.of())).isEqualTo(written);
    assertThat(store.writesToVault()).isFalse();
    assertThat(store.vaultReachable()).isFalse();
    assertThat(new RoutingSecretStore(local, provider(null), "local", profiles("workbench")).writesToVault()).isFalse();
  }

  @Test
  void readsAndDeletesWhereEachSecretLives() {
    var store = new RoutingSecretStore(local, provider(vault), "vault", profiles("dev"));
    var inVault = new VaultSecret("p", 2);
    var legacy = new LocalSecret(new byte[] {1}, new byte[] {2});
    when(vault.resolve(inVault)).thenReturn(Map.of("apiKey", "v"));
    when(local.resolve(legacy)).thenReturn(Map.of("apiKey", "l"));
    when(vault.reachable()).thenReturn(true);

    assertThat(store.resolve(inVault)).containsEntry("apiKey", "v");
    assertThat(store.resolve(legacy)).containsEntry("apiKey", "l");
    assertThat(store.vaultReachable()).isTrue();

    store.destroy(inVault);
    store.destroy(legacy);
    verify(vault).destroy(inVault);
    verify(local).destroy(legacy);
  }

  @Test
  void aVaultSecretWithoutVaultConfiguredIsAnError() {
    var store = new RoutingSecretStore(local, provider(null), "local", profiles("test"));

    assertThatThrownBy(() -> store.resolve(new VaultSecret("p", 1))).isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> store.destroy(new VaultSecret("p", 1))).isInstanceOf(IllegalStateException.class);
  }
}
