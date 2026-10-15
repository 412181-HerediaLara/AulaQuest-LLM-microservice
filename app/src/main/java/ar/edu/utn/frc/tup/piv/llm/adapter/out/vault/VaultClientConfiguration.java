package ar.edu.utn.frc.tup.piv.llm.adapter.out.vault;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.FileSystemResource;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.vault.authentication.AppRoleAuthentication;
import org.springframework.vault.authentication.AppRoleAuthenticationOptions;
import org.springframework.vault.authentication.LifecycleAwareSessionManager;
import org.springframework.vault.client.ClientHttpRequestFactoryFactory;
import org.springframework.vault.client.VaultClients;
import org.springframework.vault.client.VaultEndpoint;
import org.springframework.vault.core.VaultTemplate;
import org.springframework.vault.support.ClientOptions;
import org.springframework.vault.support.SslConfiguration;

/** Cliente del Vault de la plataforma: AppRole del equipo leído de archivos, CA
 * propia y timeouts cortos (ADR-027 §4.3). Solo existe si hay {@code VAULT_ADDR}. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnExpression("!'${llm.vault.uri:}'.isBlank()")
public class VaultClientConfiguration {
  /** Tiempo máximo para abrir la conexión con el Vault. */
  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);

  /** Tiempo máximo de espera de una respuesta del Vault. */
  private static final Duration READ_TIMEOUT = Duration.ofSeconds(3);

  /** Sesión del AppRole que renueva el token y reautentica al vencer.
   * @param uri dirección del Vault
   * @param caCert PEM de la CA de la plataforma; vacío solo en desarrollo
   * @param roleIdFile archivo con el {@code role_id}
   * @param secretIdFile archivo con el {@code secret_id}
   * @return la sesión autenticada con su cliente */
  @Bean
  VaultSession vaultSession(
      @Value("${llm.vault.uri}") String uri,
      @Value("${llm.vault.ca-cert:}") String caCert,
      @Value("${llm.vault.role-id-file}") String roleIdFile,
      @Value("${llm.vault.secret-id-file}") String secretIdFile) {
    SslConfiguration ssl =
        caCert.isBlank()
            ? SslConfiguration.unconfigured()
            : SslConfiguration.forTrustStore(
                SslConfiguration.KeyStoreConfiguration.of(new FileSystemResource(caCert)).withStoreType("PEM"));
    var factory = ClientHttpRequestFactoryFactory.create(new ClientOptions(CONNECT_TIMEOUT, READ_TIMEOUT), ssl);
    VaultEndpoint endpoint = VaultEndpoint.from(URI.create(uri));
    var rest = VaultClients.createRestTemplate(endpoint, factory);
    var login =
        new AppRoleAuthentication(
            AppRoleAuthenticationOptions.builder()
                .roleId(AppRoleAuthenticationOptions.RoleId.provided(readFile(roleIdFile)))
                .secretId(AppRoleAuthenticationOptions.SecretId.provided(readFile(secretIdFile)))
                .build(),
            rest);
    var scheduler = new ThreadPoolTaskScheduler();
    scheduler.setThreadNamePrefix("vault-session-");
    scheduler.setDaemon(true);
    scheduler.initialize();
    var sessions = new LifecycleAwareSessionManager(login, scheduler, rest);
    return new VaultSession(new VaultTemplate(endpoint, factory, sessions), sessions, scheduler);
  }

  /** @param session cliente autenticado
   * @param mount montaje KV v2
   * @param prefix prefijo de rutas del equipo
   * @param cacheTtl vencimiento de los secretos en memoria
   * @return el almacén de secretos en el Vault */
  @Bean
  VaultSecretStore vaultSecretStore(
      VaultSession session,
      @Value("${llm.vault.kv-mount:secret}") String mount,
      @Value("${llm.vault.path-prefix:tpi/g03/llm-providers}") String prefix,
      @Value("${llm.credentials.cache-ttl:PT5M}") Duration cacheTtl) {
    return new VaultSecretStore(session.template(), mount, prefix, new SecretCache(cacheTtl, Clock.systemUTC()));
  }

  private static String readFile(String file) {
    try {
      return Files.readString(Path.of(file), StandardCharsets.UTF_8).trim();
    } catch (IOException exception) {
      throw new UncheckedIOException("No se pudo leer la credencial del Vault: " + file, exception);
    }
  }

  /** @param template cliente del Vault
   * @param sessions renovación del token
   * @param scheduler hilo de la renovación */
  public record VaultSession(
      VaultTemplate template, LifecycleAwareSessionManager sessions, ThreadPoolTaskScheduler scheduler)
      implements AutoCloseable {
    /** Revoca el token y apaga el hilo de renovación. */
    @Override
    public void close() {
      sessions.destroy();
      scheduler.shutdown();
    }
  }
}
