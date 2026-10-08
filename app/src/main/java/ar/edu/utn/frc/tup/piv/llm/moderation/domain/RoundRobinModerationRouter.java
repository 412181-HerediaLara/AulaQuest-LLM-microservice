package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationAvailabilityPort;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

/** Router de clasificadores (EP-08, H04-03): en ROUND_ROBIN arranca en el turno
 * del contador; en PRIORITY, siempre en el primero (H05-05). Salta los que
 * tienen breaker abierto y hace hasta maxAttempts intentos. Sin resultado
 * devuelve vacío y el caso de uso decide PENDING (D4). Dominio puro. */
public class RoundRobinModerationRouter {

  /** Intentos reales por candidato, por defecto. */
  public static final int DEFAULT_MAX_ATTEMPTS = 2;

  /** Proveedores candidatos, en orden de turno. */
  private final List<ModerationClassifierCandidate> candidates;
  /** Disponibilidad por proveedor (breaker). */
  private final ModerationAvailabilityPort availability;
  /** Turno actual del Round Robin. */
  private final AtomicInteger counter;
  /** Intentos reales máximos por candidato. */
  private final int maxAttempts;
  /** Turno rotativo o prioridad fija. */
  private final ModerationRoutingMode routingMode;

  /** @param candidatesParam proveedores candidatos
   * @param availabilityParam disponibilidad por proveedor */
  public RoundRobinModerationRouter(
      List<ModerationClassifierCandidate> candidatesParam,
      ModerationAvailabilityPort availabilityParam) {
    this(candidatesParam, availabilityParam, DEFAULT_MAX_ATTEMPTS);
  }

  /** @param candidatesParam proveedores candidatos
   * @param availabilityParam disponibilidad por proveedor
   * @param maxAttemptsParam intentos reales máximos (al menos 1) */
  public RoundRobinModerationRouter(
      List<ModerationClassifierCandidate> candidatesParam,
      ModerationAvailabilityPort availabilityParam,
      int maxAttemptsParam) {
    this(candidatesParam, availabilityParam, maxAttemptsParam, ModerationRoutingMode.ROUND_ROBIN);
  }

  /** @param candidatesParam proveedores candidatos, en orden de prioridad
   * @param availabilityParam disponibilidad por proveedor
   * @param maxAttemptsParam intentos reales máximos (al menos 1)
   * @param modeParam turno rotativo o prioridad fija (null: ROUND_ROBIN) */
  public RoundRobinModerationRouter(
      List<ModerationClassifierCandidate> candidatesParam,
      ModerationAvailabilityPort availabilityParam,
      int maxAttemptsParam,
      ModerationRoutingMode modeParam) {
    this.candidates = List.copyOf(candidatesParam != null ? candidatesParam : List.of());
    if (availabilityParam == null) {
      throw new IllegalArgumentException("availability no puede ser null");
    }
    this.availability = availabilityParam;
    this.counter = new AtomicInteger(0);
    this.maxAttempts = Math.max(1, maxAttemptsParam);
    this.routingMode = modeParam != null ? modeParam : ModerationRoutingMode.ROUND_ROBIN;
  }

  /** Clasifica con el proveedor del turno (o el primero, en PRIORITY); si
   * falla, prueba el siguiente (failover). No pensado para extensión.
   * @param request candidato a verificar
   * @return el primer resultado, o vacío si no hubo proveedor que respondiera */
  public Optional<ClassificationResult> classify(ClassificationRequest request) {
    int n = candidates.size();
    if (n == 0) {
      return Optional.empty();
    }

    int start = routingMode == ModerationRoutingMode.PRIORITY ? 0 : counter.getAndIncrement();
    int attempts = 0;

    for (int i = 0; i < n && attempts < maxAttempts; i++) {
      ModerationClassifierCandidate candidate = candidates.get(Math.floorMod(start + i, n));
      if (!availability.isAvailable(candidate.provider())) {
        continue;
      }
      attempts++;
      Optional<ClassificationResult> result = tryClassify(candidate, request);
      if (result.isPresent()) {
        return result;
      }
    }
    return Optional.empty();
  }

  /** No pensado para extensión.
   * @return el modo de ruteo vigente */
  public ModerationRoutingMode mode() {
    return routingMode;
  }

  /** @return cantidad de proveedores candidatos configurados */
  public int candidateCount() {
    return candidates.size();
  }

  /** @param candidate proveedor del turno
   * @param request candidato a verificar
   * @return su resultado, o vacío si el proveedor falló */
  private static Optional<ClassificationResult> tryClassify(
      ModerationClassifierCandidate candidate, ClassificationRequest request) {
    try {
      return Optional.of(candidate.classifier().classify(request));
    } catch (RuntimeException e) {
      return Optional.empty();
    }
  }
}
