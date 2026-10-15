package ar.edu.utn.frc.tup.piv.fixtures.configuration;

import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Credenciales fixture M2M de laboratorio, sobreescribibles por entorno.
 * No son secretos reales.
 * @param tokenTtlSeconds vigencia de los tokens emitidos
 * @param jwtSecret secreto HS256 de laboratorio, igual al del fake-gateway
 * @param clients clientes fixture registrados, con su audiencia y scopes
 */
@ConfigurationProperties(prefix = "fixtures.m2m")
public record FixturesProperties(long tokenTtlSeconds, String jwtSecret, List<ClientProperties> clients) {

  /** Longitud mínima del secreto HS256 en bytes. */
  private static final int MIN_SECRET_BYTES = 32;

  /**
   * Valida el secreto al arrancar.
   */
  public FixturesProperties {
    if (jwtSecret == null || jwtSecret.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
      throw new IllegalArgumentException("fixtures.m2m.jwt-secret debe tener al menos 32 bytes");
    }
  }

  /**
   * Credencial de un cliente fixture.
   * @param clientId identificador del cliente
   * @param clientSecret secreto fixture del cliente
   * @param audience única audiencia que el cliente puede solicitar
   * @param scopes scopes que el cliente puede solicitar
   */
  public record ClientProperties(String clientId, String clientSecret, String audience, List<String> scopes) {
  }
}
