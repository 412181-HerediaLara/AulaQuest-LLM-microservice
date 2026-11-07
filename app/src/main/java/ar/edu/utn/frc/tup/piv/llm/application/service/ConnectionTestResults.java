package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.service.ProviderCredentialAdminService.ConnectionResult;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

// La pantalla de Modelos LLM prueba cada credencial guardada al cargar: sin
// caché, recargar dentro del minuto martilla al proveedor (y antes chocaba con
// el tope por usuario y vaciaba el selector). El resultado de una credencial
// guardada vale un minuto si es un éxito o un rechazo definitivo (key o
// configuración inválida, el 422 de ApiExceptionHandler): una key revocada no
// puede llamarlo en cada recarga. Un timeout, un 429 o un 5xx vale pocos
// segundos: recargar se recupera rápido, pero un proveedor caído no recibe una
// llamada por pedido (estas rutas no tienen tope por usuario). Rotar o editar
// la key lo invalida.
/** Último resultado de "Probar conexión" por credencial guardada. */
@Component
public class ConnectionTestResults {
  /** Cuánto vale el resultado de una credencial guardada. */
  static final Duration TTL = Duration.ofMinutes(1);

  /** Cuánto vale una falla pasajera del proveedor (timeout, 429, 5xx). */
  static final Duration TRANSIENT_TTL = Duration.ofSeconds(10);

  /** Códigos legacy (sin categoría) de key o configuración inválida. */
  private static final Set<String> DEFINITIVE_CODES = Set.of(
      "INVALID_PROVIDER", "PROVIDER_NOT_INSTALLED", "INVALID_CONFIGURATION", "INVALID_CREDENTIAL",
      "PROVIDER_AUTHENTICATION_FAILED", "PROVIDER_INVALID_REQUEST", "PROVIDER_MODEL_NOT_FOUND");

  /** Prefijo de los 4xx del proveedor, que valen como rechazo salvo el 429. */
  private static final String HTTP_4XX = "PROVIDER_HTTP_4";

  /** Código del 429 del proveedor: es pasajero aunque sea un 4xx. */
  private static final String HTTP_429 = "PROVIDER_HTTP_429";

  // Se guarda la prueba en curso como futuro: compute solo elige cuál vale, y
  // la
  // llamada al proveedor corre fuera del lock del mapa, sin frenar a otras
  // credenciales ni a invalidate.
  /** Última prueba de cada credencial, terminada o en curso. */
  private final Map<UUID, CompletableFuture<Entry>> cache = new ConcurrentHashMap<>();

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
   * @return el último resultado si sigue valiendo, o el de una prueba nueva
   * @throws ProviderException si el proveedor la rechazó ahora o hace poco */
  public ConnectionResult cached(UUID credential, Supplier<ConnectionResult> probe) {
    Instant now = clock.instant();
    // Sin desalojo el mapa guardaría una entrada por cada credencial probada
    // alguna vez; así solo quedan las pruebas en curso y las vigentes.
    cache.values().removeIf(done -> done.isDone() && !fresh(done, now));
    CompletableFuture<Entry> mine = new CompletableFuture<>();
    CompletableFuture<Entry> current = cache.compute(credential, (id, previous) ->
        previous != null && (!previous.isDone() || fresh(previous, now)) ? previous : mine);
    if (mine.equals(current)) {
      run(credential, mine, now, probe);
    }
    try {
      return current.join().outcome();
    } catch (CompletionException wrapped) {
      throw unwrap(wrapped);
    }
  }

  /** @return pruebas guardadas, en curso o vigentes */
  int size() {
    return cache.size();
  }

  /** Olvida el resultado: la próxima prueba usa la key o la configuración nueva.
   * @param credential credencial rotada, editada o quitada */
  public void invalidate(UUID credential) {
    cache.remove(credential);
  }

  private void run(UUID credential, CompletableFuture<Entry> mine, Instant now, Supplier<ConnectionResult> probe) {
    try {
      mine.complete(new Entry(now, TTL, probe.get(), null));
    } catch (ProviderException e) {
      mine.complete(new Entry(now, definitive(e) ? TTL : TRANSIENT_TTL, null, e));
    } catch (RuntimeException e) {
      forget(credential, mine, e);
    } finally {
      // Un Error sigue subiendo en este hilo; los que esperaban esta prueba
      // reciben una falla en vez de quedar colgados, y no queda en el caché.
      if (!mine.isDone()) {
        forget(credential, mine, new IllegalStateException("La prueba de conexión no terminó"));
      }
    }
  }

  private void forget(UUID credential, CompletableFuture<Entry> mine, RuntimeException failure) {
    cache.remove(credential, mine);
    mine.completeExceptionally(failure);
  }

  private static boolean fresh(CompletableFuture<Entry> done, Instant now) {
    return !done.isCompletedExceptionally() && done.join().validAt(now);
  }

  /** @param e rechazo del proveedor
   * @return {@code true} si repetir la prueba sin cambiar la key daría lo mismo */
  static boolean definitive(ProviderException e) {
    return switch (e.category()) {
      case ACCESS_DENIED, INVALID_CONFIGURATION, INVALID_REQUEST, RESOURCE_NOT_FOUND, REQUEST_TOO_LARGE -> true;
      case CAPACITY_LIMITED, TIMEOUT, TRANSPORT_FAILURE, PROVIDER_FAILURE -> false;
      case UNKNOWN -> e.code() != null && (DEFINITIVE_CODES.contains(e.code())
          || e.code().startsWith(HTTP_4XX) && !HTTP_429.equals(e.code()));
    };
  }

  private static RuntimeException unwrap(CompletionException wrapped) {
    return wrapped.getCause() instanceof RuntimeException cause ? cause : wrapped;
  }

  /** Resultado o rechazo del proveedor, cuándo se obtuvo y cuánto vale.
   * @param at cuándo se probó
   * @param ttl cuánto vale
   * @param result lo que respondió el proveedor, si aceptó
   * @param failure por qué rechazó, si rechazó */
  private record Entry(Instant at, Duration ttl, ConnectionResult result, ProviderException failure) {
    boolean validAt(Instant now) {
      return now.isBefore(at.plus(ttl));
    }

    ConnectionResult outcome() {
      if (failure != null) {
        throw failure;
      }
      return result;
    }
  }
}
