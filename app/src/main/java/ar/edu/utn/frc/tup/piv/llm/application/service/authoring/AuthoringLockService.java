package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuthoringJobStore;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJob;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricPreflightResult;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** Bloqueo del modo A, sin tabla: sale de las últimas validaciones previas
 * terminadas de la persona en el curso. N insuficientes seguidas, con la
 * última hace menos de los minutos de bloqueo, bloquean hasta que pasen.
 * Solo cuentan las COMPLETED: una falla del proveedor no castiga al docente. */
@Service
@DetailedPromptEnabled
public class AuthoringLockService {
  /** Trabajos del asistente. */
  private final AuthoringJobStore store;
  /** Lector JSON. */
  private final AuthoringJson json;
  /** Intentos y minutos. */
  private final RubricAuthoringProperties limits;
  /** Reloj. */
  private final Clock clock;

  /** @param storeParam trabajos del asistente
   * @param mapperParam lector JSON
   * @param propertiesParam intentos y minutos */
  @Autowired
  public AuthoringLockService(AuthoringJobStore storeParam, ObjectMapper mapperParam,
      RubricAuthoringProperties propertiesParam) {
    this(storeParam, mapperParam, propertiesParam, Clock.systemUTC());
  }

  /** @param storeParam trabajos del asistente
   * @param mapperParam lector JSON
   * @param propertiesParam intentos y minutos
   * @param clockParam reloj */
  AuthoringLockService(AuthoringJobStore storeParam, ObjectMapper mapperParam,
      RubricAuthoringProperties propertiesParam, Clock clockParam) {
    this.store = storeParam;
    this.json = new AuthoringJson(mapperParam);
    this.limits = propertiesParam;
    this.clock = clockParam;
  }

  /** @param owner curso y persona
   * @return si está bloqueada, hasta cuándo e intentos usados en la racha */
  public LockStatus status(AuthoringJob.Owner owner) {
    var recent = store.recentCompleted(owner, AuthoringJobKind.RUBRIC_PREFLIGHT, limits.getMaxAttempts());
    Duration lock = Duration.ofMinutes(limits.getLockMinutes());
    Instant now = clock.instant();
    if (recent.isEmpty() || !recent.getFirst().finishedAt().plus(lock).isAfter(now)) {
      return new LockStatus(false, null, 0);
    }
    int streak = 0;
    for (var finished : recent) {
      if (sufficient(finished.job())) {
        break;
      }
      streak++;
    }
    if (streak < limits.getMaxAttempts()) {
      return new LockStatus(false, null, streak);
    }
    return new LockStatus(true, recent.getFirst().finishedAt().plus(lock), streak);
  }

  /** @param owner curso y persona
   * @throws AuthoringBlockedException si está bloqueada (429) */
  public void requireUnblocked(AuthoringJob.Owner owner) {
    LockStatus status = status(owner);
    if (status.blocked()) {
      long seconds = Math.max(1, Duration.between(clock.instant(), status.blockedUntil()).toSeconds());
      throw new AuthoringBlockedException(status.blockedUntil(), seconds);
    }
  }

  /** @return límites del armado */
  public RubricAuthoringProperties properties() {
    return limits;
  }

  private boolean sufficient(AuthoringJob job) {
    return job.payload().result() != null
        && json.read(job.payload().result(), RubricPreflightResult.class).sufficient();
  }

  /** @param blocked si no puede pedir otra
   * @param blockedUntil hasta cuándo, o {@code null}
   * @param attemptsUsed insuficientes seguidas que cuentan */
  public record LockStatus(boolean blocked, Instant blockedUntil, int attemptsUsed) { }
}
