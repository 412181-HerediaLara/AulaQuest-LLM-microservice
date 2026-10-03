package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationAvailabilityPort;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

/** Round Robin de clasificadores (EP-08, H04-03): arranca en el turno del
 * contador, salta los proveedores con breaker abierto y hace hasta maxAttempts
 * intentos. Sin resultado devuelve vacío y el caso de uso decide PENDING (D4:
 * no inventa un resultado). Dominio puro. */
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
    this.candidates = List.copyOf(candidatesParam != null ? candidatesParam : List.of());
    if (availabilityParam == null) {
      throw new IllegalArgumentException("availability no puede ser null");
    }
    this.availability = availabilityParam;
    this.counter = new AtomicInteger(0);
    this.maxAttempts = Math.max(1, maxAttemptsParam);
  }

  /** Clasifica rotando entre los proveedores disponibles; si el del turno
   * falla, prueba el siguiente (failover). No pensado para extensión.
   * @param request candidato a verificar
   * @return el primer resultado, o vacío si no hubo proveedor que respondiera */
  public Optional<ClassificationResult> classify(ClassificationRequest request) {
    int n = candidates.size();
    if (n == 0) {
      return Optional.empty();
    }

    int start = counter.getAndIncrement();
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
