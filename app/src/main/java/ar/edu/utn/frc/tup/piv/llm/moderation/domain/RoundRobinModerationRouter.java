package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationAvailabilityPort;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/** Router de clasificadores (EP-08, H04-03): en ROUND_ROBIN arranca en el
 * turno; en PRIORITY, en el primero (H05-05). Salta breakers abiertos, hace
 * hasta maxAttempts intentos y aplica la severidad (MOD-H11); sin resultado
 * dice si fue un corte pasajero (PENDING, D4) o la IA fuera de servicio.
 * Candidatos fijos o leídos de una fuente en cada llamada. Dominio puro. */
public class RoundRobinModerationRouter {

  /** Intentos reales por candidato, por defecto. */
  public static final int DEFAULT_MAX_ATTEMPTS = 2;

  /** Proveedores candidatos, en orden de turno. */
  private final Supplier<List<ModerationClassifierCandidate>> candidates;
  /** Disponibilidad por proveedor (breaker). */
  private final ModerationAvailabilityPort availability;
  /** Política que traduce la respuesta de cada proveedor a severidad. */
  private final SeverityClassifier severity;
  /** Turno actual del Round Robin. */
  private final AtomicInteger counter;
  /** Intentos reales máximos por candidato. */
  private final int maxAttempts;
  /** Turno rotativo o prioridad fija. */
  private final ModerationRoutingMode routingMode;
  /** Adapter-supplied safe diagnosis; configured before publishing the router. */
  private java.util.function.Function<RuntimeException, String> diagnosis = failure -> "TECHNICAL_FAILURE";

  /** @param resolver safe exception classifier
   * @return this router, configured at construction time */
  public final RoundRobinModerationRouter diagnosedBy(java.util.function.Function<RuntimeException, String> resolver) {
    diagnosis = java.util.Objects.requireNonNull(resolver);
    return this;
  }


  /** Resultado del ruteo: el veredicto, o por qué no lo hubo.
   * @param verdict veredicto con severidad, o {@code null} si nadie respondió
   * @param outOfService sin veredicto: true si la IA está fuera de servicio
   *     (sin cuota del día), false si fue un corte pasajero, breakers abiertos
   *     o sin candidatos: lo resuelve la cola
   * @param diagnosticCode safe optional operational diagnosis */
  public record Routing(ProviderVerdict verdict, boolean outOfService, String diagnosticCode) {
    /** IA sin cuota: deciden los detectores deterministas. */
    public static final Routing OUT_OF_SERVICE = new Routing(null, true);
    /** Corte pasajero, breakers abiertos o sin candidatos: PENDING y cola. */
    public static final Routing UNANSWERED = new Routing(null, false, "MODEL_NOT_CONFIGURED");
    /** Compatibility constructor.
     * @param verdictParam classified verdictParam
     * @param outOfServiceParam explicit quota exhaustion */
    public Routing(ProviderVerdict verdictParam, boolean outOfServiceParam) {
      this(verdictParam, outOfServiceParam, outOfServiceParam ? "QUOTA_EXHAUSTED" : "PROVIDER_UNAVAILABLE");
    }


  }

  /** @param candidatesParam proveedores candidatos
   * @param availabilityParam disponibilidad por proveedor
   * @param severityParam política de severidad */
  public RoundRobinModerationRouter(
      List<ModerationClassifierCandidate> candidatesParam,
      ModerationAvailabilityPort availabilityParam,
      SeverityClassifier severityParam) {
    this(candidatesParam, availabilityParam, severityParam, DEFAULT_MAX_ATTEMPTS);
  }

  /** @param candidatesParam proveedores candidatos
   * @param availabilityParam disponibilidad por proveedor
   * @param severityParam política de severidad
   * @param maxAttemptsParam intentos reales máximos (al menos 1) */
  public RoundRobinModerationRouter(
      List<ModerationClassifierCandidate> candidatesParam,
      ModerationAvailabilityPort availabilityParam,
      SeverityClassifier severityParam,
      int maxAttemptsParam) {
    this(
        candidatesParam,
        availabilityParam,
        severityParam,
        maxAttemptsParam,
        ModerationRoutingMode.ROUND_ROBIN);
  }

  /** @param candidatesParam proveedores candidatos, en orden de prioridad
   * @param availabilityParam disponibilidad por proveedor
   * @param severityParam política de severidad
   * @param maxAttemptsParam intentos reales máximos (al menos 1)
   * @param modeParam turno rotativo o prioridad fija (null: ROUND_ROBIN) */
  public RoundRobinModerationRouter(
      List<ModerationClassifierCandidate> candidatesParam,
      ModerationAvailabilityPort availabilityParam,
      SeverityClassifier severityParam,
      int maxAttemptsParam,
      ModerationRoutingMode modeParam) {
    this(fixed(candidatesParam), availabilityParam, severityParam, maxAttemptsParam, modeParam);
  }

  private RoundRobinModerationRouter(
      Supplier<List<ModerationClassifierCandidate>> candidatesParam,
      ModerationAvailabilityPort availabilityParam,
      SeverityClassifier severityParam,
      int maxAttemptsParam,
      ModerationRoutingMode modeParam) {
    this.candidates = candidatesParam;
    if (availabilityParam == null) {
      throw new IllegalArgumentException("availability no puede ser null");
    }
    if (severityParam == null) {
      throw new IllegalArgumentException("severity no puede ser null");
    }
    this.availability = availabilityParam;
    this.severity = severityParam;
    this.counter = new AtomicInteger(0);
    this.maxAttempts = Math.max(1, maxAttemptsParam);
    this.routingMode = modeParam != null ? modeParam : ModerationRoutingMode.ROUND_ROBIN;
  }

  /** @param source candidatos vigentes en orden de prioridad (nula: vacía)
   * @param availabilityParam disponibilidad por proveedor
   * @param severityParam política de severidad
   * @param maxAttemptsParam intentos reales máximos (al menos 1)
   * @param modeParam turno rotativo o prioridad fija (null: ROUND_ROBIN)
   * @return router que lee los candidatos de la fuente en cada llamada */
  public static RoundRobinModerationRouter fromSource(
      Supplier<List<ModerationClassifierCandidate>> source,
      ModerationAvailabilityPort availabilityParam,
      SeverityClassifier severityParam,
      int maxAttemptsParam,
      ModerationRoutingMode modeParam) {
    if (source == null) {
      throw new IllegalArgumentException("source no puede ser null");
    }
    return new RoundRobinModerationRouter(
        () -> nonNull(source.get()), availabilityParam, severityParam, maxAttemptsParam, modeParam);
  }

  /** Clasifica con el proveedor del turno (o el primero, en PRIORITY); si
   * falla, prueba el siguiente (failover). No pensado para extensión.
   * @param request candidato a verificar
   * @return el primer veredicto, o vacío si no hubo proveedor que respondiera */
  public final Optional<ProviderVerdict> classify(ClassificationRequest request) {
    // Final: un doble o decorador sobrescribe route(), así no queda
    // desconectado
    // del caso de uso en vivo, que llama a route().
    return Optional.ofNullable(route(request).verdict());
  }

  /** Como {@link #classify}, pero sin veredicto dice si la IA está fuera de
   * servicio (solo sin cuota) o fue un corte pasajero. Punto de extensión.
   * @param request candidato a verificar
   * @return el veredicto, o el motivo de que no lo haya */
  public Routing route(ClassificationRequest request) {
    List<ModerationClassifierCandidate> current = candidates.get();
    int n = current.size();
    if (n == 0) {
      // Sin candidatos es un error de configuración: falla del lado seguro.
      return Routing.UNANSWERED;
    }

    int start = routingMode == ModerationRoutingMode.PRIORITY ? 0 : counter.getAndIncrement();
    int attempts = 0;
    boolean noQuota = false;
    boolean blip = false;
    String diagnostic = "PROVIDER_UNAVAILABLE";

    for (int i = 0; i < n && attempts < maxAttempts; i++) {
      ModerationClassifierCandidate candidate = current.get(Math.floorMod(start + i, n));
      if (!availability.isAvailable(candidate.provider())) {
        blip = true;
        diagnostic = "CIRCUIT_OPEN";
        continue;
      }
      attempts++;
      try {
        return new Routing(severity.assess(candidate.classifier().classify(request)), false, null);
      } catch (ModerationQuotaExhaustedException e) {
        noQuota = true;

      } catch (RuntimeException e) {
        blip = true;
        diagnostic = diagnosis.apply(e);
      }
    }
    // Un breaker abierto también sale de errores pasajeros: no alcanza para
    // publicar sin IA. Solo la cuota agotada, sin otra falla, es fuera de
    // servicio.
    return noQuota && !blip ? Routing.OUT_OF_SERVICE : new Routing(null, false, diagnostic);
  }

  /** No pensado para extensión.
   * @return el modo de ruteo vigente */
  public ModerationRoutingMode mode() {
    return routingMode;
  }

  /** @return cantidad de proveedores candidatos configurados */
  public int candidateCount() {
    return candidates.get().size();
  }

  private static Supplier<List<ModerationClassifierCandidate>> fixed(
      List<ModerationClassifierCandidate> candidatesParam) {
    List<ModerationClassifierCandidate> copy = nonNull(candidatesParam);
    return () -> copy;
  }

  private static List<ModerationClassifierCandidate> nonNull(
      List<ModerationClassifierCandidate> candidatesParam) {
    return List.copyOf(candidatesParam != null ? candidatesParam : List.of());
  }
}
