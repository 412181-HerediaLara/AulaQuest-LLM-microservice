package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagBenchmarkPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagBenchmarkRun;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import org.springframework.dao.DuplicateKeyException;

/** Idempotencia de las corridas del benchmark por clave (auditoría EP-09, T03).
 * Dos envíos concurrentes con la misma clave producen una única corrida: el
 * primero persiste y el segundo relee la corrida ya guardada. Se extrae de
 * {@link RagBenchmarkService} para mantener la cohesión de ese runner. */
final class RagBenchmarkIdempotency {

  /** Longitud máxima admitida de la clave (columna de V154). */
  static final int MAX_KEY_LENGTH = 200;

  /** Persistencia de corridas, con su clave de idempotencia. */
  private final RagBenchmarkPort repository;

  /** @param repositoryParam persistencia de corridas del benchmark */
  RagBenchmarkIdempotency(RagBenchmarkPort repositoryParam) {
    this.repository = repositoryParam;
  }

  /** Ejecuta el cálculo salvo que la clave ya haya producido una corrida.
   * @param idempotencyKey clave recibida, o {@code null} para el camino histórico
   * @param computation cálculo de la corrida cuando la clave no está usada
   * @return la corrida nueva, o la ya persistida con esa clave */
  RagBenchmarkRun run(String idempotencyKey, Supplier<RagBenchmarkRun> computation) {
    String key = normalize(idempotencyKey);
    if (key != null) {
      Optional<RagBenchmarkRun> existing = repository.findRunByIdempotencyKey(key);
      if (existing.isPresent()) {
        return existing.get();
      }
    }
    RagBenchmarkRun run = computation.get();
    try {
      repository.saveRun(run, key);
    } catch (DuplicateKeyException concurrent) {
      // Otra corrida con la misma clave ganó la carrera (índice único de V154).
      return repository.findRunByIdempotencyKey(key).orElseThrow(() -> concurrent);
    }
    return run;
  }

  /** @param idempotencyKey clave recibida
   * @return la clave recortada, o {@code null} si viene ausente o en blanco;
   *     si supera el máximo admitido lanza una validación 422 */
  private static String normalize(String idempotencyKey) {
    if (idempotencyKey == null || idempotencyKey.isBlank()) {
      return null;
    }
    String key = idempotencyKey.trim();
    if (key.length() > MAX_KEY_LENGTH) {
      throw CatalogCodes.unprocessable(
          "Idempotency-Key no puede superar " + MAX_KEY_LENGTH + " caracteres",
          "idempotencyKey", CatalogCodes.VALIDATION_TOO_LONG, Map.of("max", MAX_KEY_LENGTH));
    }
    return key;
  }
}
