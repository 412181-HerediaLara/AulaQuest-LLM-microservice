package ar.edu.utn.frc.tup.piv.llm.provider.spi;

import java.util.Map;

/** Config pública y secretos ya desencriptados, listos para una invocación;
 * material de vida corta, no se persiste así.
 * @param providerKey clave del proveedor dueño de esta credencial
 * @param configuration parámetros públicos (no sensibles)
 * @param secrets valores desencriptados sensibles (API keys, tokens) */
public record ProviderCredentialMaterial(
    String providerKey, Map<String, String> configuration, Map<String, String> secrets) {
  /** Copia {@code configuration} y {@code secrets} a mapas inmutables. */
  public ProviderCredentialMaterial {
    configuration = Map.copyOf(configuration);
    secrets = Map.copyOf(secrets);
  }

  /** @return el valor de configuración para {@code key}, o {@code null} si no existe */
  public String configuration(String key) {
    return configuration.get(key);
  }

  /** @return el secreto desencriptado para {@code key}, o {@code null} si no existe */
  public String secret(String key) {
    return secrets.get(key);
  }

  /** @return representación que nunca incluye los secretos */
  @Override
  public String toString() {
    return "ProviderCredentialMaterial[providerKey=" + providerKey + ", configuration=" + configuration
        + ", secrets=[REDACTED]]";
  }
}
