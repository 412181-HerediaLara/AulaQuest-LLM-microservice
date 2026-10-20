package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.service.ProviderCredentialAdminService.ConnectionResult;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

// La pantalla de Modelos LLM prueba cada credencial guardada al cargar: sin
// caché, recargar dentro del minuto martilla al proveedor (y antes chocaba con
// el tope por usuario y vaciaba el selector). El resultado de una credencial
// guardada vale un minuto, sea éxito o rechazo del proveedor: una key revocada
// tampoco puede llamarlo en cada recarga. Rotar o editar la key lo invalida.
/** Último resultado de "Probar conexión" por credencial guardada. */
@Component
public class ConnectionTestResults {
  /** Cuánto vale el resultado de una credencial guardada. */
  static final Duration TTL = Duration.ofMinutes(1);

  /** Último resultado de cada credencial. */
  private final Map<UUID, Entry> cache = new ConcurrentHashMap<>();

  /** Reloj UTC. */
  private final Clock clock;

  /** @param clockParam reloj UTC */
  public ConnectionTestResults(Clock clockParam) {
    this.clock = clockParam;
  }

  /** Pruebas simultáneas de la misma credencial esperan una sola llamada al
   * proveedor en lugar de salir todas.
   * @param credential credencial guardada
   * @param probe prueba real contra el proveedor
   * @return el resultado de hace menos de un minuto, o el de una prueba nueva
   * @throws ProviderException si el proveedor rechazó la prueba en el último minuto */
  public ConnectionResult cached(UUID credential, Supplier<ConnectionResult> probe) {
    Instant now = clock.instant();
    return cache.compute(credential, (id, hit) -> hit != null && now.isBefore(hit.at().plus(TTL))
        ? hit : Entry.probe(now, probe)).outcome();
  }

  /** Olvida el resultado: la próxima prueba usa la key o la configuración nueva.
   * @param credential credencial rotada, editada o quitada */
  public void invalidate(UUID credential) {
    cache.remove(credential);
  }

  /** Resultado o rechazo, y cuándo se obtuvo.
   * @param at cuándo se probó
   * @param result lo que respondió el proveedor, si aceptó
   * @param failure por qué rechazó, si rechazó */
  private record Entry(Instant at, ConnectionResult result, ProviderException failure) {
    static Entry probe(Instant at, Supplier<ConnectionResult> probe) {
      try {
        return new Entry(at, probe.get(), null);
      } catch (ProviderException e) {
        return new Entry(at, null, e);
      }
    }

    ConnectionResult outcome() {
      if (failure != null) {
        throw failure;
      }
      return result;
    }
  }
}
