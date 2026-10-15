package ar.edu.utn.frc.tup.piv.llm.adapter.out.vault;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.VaultSecret;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Secretos leídos del Vault, en memoria y con vencimiento (ADR-027 §4.4). La
 * clave es ruta + versión: rotar cambia la versión y la entrada vieja se ignora. */
final class SecretCache {
  /** Vencimiento máximo admitido; un TTL más largo se recorta a este. */
  private static final Duration MAX_TTL = Duration.ofMinutes(5);

  /** Secretos vigentes por referencia. */
  private final Map<VaultSecret, Entry> entries = new ConcurrentHashMap<>();

  /** Cuánto vive cada entrada. */
  private final Duration ttl;

  /** Reloj para decidir el vencimiento. */
  private final Clock clock;

  /** @param ttlParam vencimiento pedido; nunca más de 5 minutos
   * @param clockParam reloj para el vencimiento */
  SecretCache(Duration ttlParam, Clock clockParam) {
    this.ttl = ttlParam.compareTo(MAX_TTL) > 0 ? MAX_TTL : ttlParam;
    this.clock = clockParam;
  }

  /** @param key ruta y versión
   * @return los secretos si siguen vigentes */
  Optional<Map<String, String>> get(VaultSecret key) {
    Entry entry = entries.get(key);
    if (entry == null) {
      return Optional.empty();
    }
    if (!clock.instant().isBefore(entry.expiresAt())) {
      entries.remove(key, entry);
      return Optional.empty();
    }
    return Optional.of(entry.secrets());
  }

  /** @param key ruta y versión
   * @param secrets secretos a guardar en memoria */
  void put(VaultSecret key, Map<String, String> secrets) {
    entries.put(key, new Entry(Map.copyOf(secrets), clock.instant().plus(ttl)));
  }

  /** @param path ruta cuyas versiones dejan de valer */
  void evict(String path) {
    entries.keySet().removeIf(key -> key.path().equals(path));
  }

  /** @param secrets secretos en claro
   * @param expiresAt momento en que dejan de valer */
  private record Entry(Map<String, String> secrets, Instant expiresAt) { }
}
