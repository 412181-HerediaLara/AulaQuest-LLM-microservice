package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CalibrationConflictException;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/** Store temporal en memoria; reemplazar por almacenamiento durable de
 * tokens junto con challenges-service. */
@Component
public class CalibrationMigrationConfirmation {
  /** Tiempo de vida del token de confirmación, en segundos. */
  private static final long CONFIRMATION_TTL_SECONDS = 600;
  /** Previews emitidos por token, pendientes de confirmar o expirar. */
  private final Map<String, Preview> previews;

  /** Crea el registro de previews de migración pendiente. */
  public CalibrationMigrationConfirmation() {
    this.previews = new ConcurrentHashMap<>();
  }

  /** Emite un token para migrar desafíos a una calibración, válido por
   * {@value #CONFIRMATION_TTL_SECONDS} s.
   * @param course id del curso/cohorte
   * @param run id de la corrida de calibración a activar
   * @param migrable desafíos elegibles para migrar en esta confirmación
   * @return token de confirmación a consumir con {@link #consume} */
  public String issue(UUID course, UUID run, Set<UUID> migrable) {
    String token = UUID.randomUUID().toString();
    previews.put(
        token,
        new Preview(
            course, run, Set.copyOf(migrable), Instant.now().plusSeconds(CONFIRMATION_TTL_SECONDS)));
    return token;
  }

  /** @param token preview token
   * @return expiration instant while the token remains available
   */
  public java.util.Optional<Instant> expiresAt(String token) {
    Preview preview = token == null ? null : previews.get(token);
    return preview == null ? java.util.Optional.empty() : java.util.Optional.of(preview.expires());
  }

  /** @param token token emitido por {@link #issue}, se consume de un solo uso
   * @param course id del curso/cohorte esperado
   * @param run id de la corrida de calibración esperada
   * @param selected desafíos elegidos, debe ser subconjunto de los elegibles
   * @return los mismos {@code selected}, ya validados
   * @throws IllegalStateException si no existe, expiró o no coincide */
  public Set<UUID> consume(String token, UUID course, UUID run, Set<UUID> selected) {
    Preview p = token == null ? null : previews.remove(token);
    if (p == null
        || p.expires().isBefore(Instant.now())
        || !p.course().equals(course)
        || !p.run().equals(run)
        || selected == null
        || !p.migrable().containsAll(selected)) {
      throw new CalibrationConflictException(
          "CALIBRATION_PREVIEW_INVALID", "Confirmación de migración inválida");
    }
    return selected;
  }

  private record Preview(UUID course, UUID run, Set<UUID> migrable, Instant expires) { }
}
