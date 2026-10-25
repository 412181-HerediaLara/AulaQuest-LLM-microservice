package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Confirma que un curso con intentos estacionados quedó sin IA antes de
 * purgarlos: purgar no tiene vuelta atrás, así que la lectura sin IA tiene que
 * sostenerse un tiempo mínimo. Vive en memoria: un reinicio o cada réplica
 * vuelven a empezar la cuenta, que es lo prudente. */
@Component
public final class NoAiConfirmation {
  /** Minutos por defecto entre la primera lectura sin IA y la que confirma. */
  static final long DEFAULT_MINUTES = 10;
  /** Logger de la primera lectura sin IA de un curso. */
  private static final Logger LOG = LoggerFactory.getLogger(NoAiConfirmation.class);

  /** Tiempo mínimo entre la primera lectura sin IA y la que confirma. */
  private final Duration window;
  /** Reloj de las lecturas; fijo en los tests. */
  private final Clock clock;
  /** Primera lectura sin IA de cada curso todavía sin confirmar. */
  private final Map<UUID, Instant> firstSeen = new ConcurrentHashMap<>();

  /** @param minutes tiempo mínimo, en minutos, para confirmar un curso sin IA */
  @Autowired
  public NoAiConfirmation(
      @Value("${llm.evaluation.no-ai-confirmation-minutes:" + DEFAULT_MINUTES + "}") long minutes) {
    this(Duration.ofMinutes(minutes), Clock.systemUTC());
  }

  /** @param windowParam tiempo mínimo entre la primera lectura y la que confirma
   * @param clockParam reloj de las lecturas */
  public NoAiConfirmation(Duration windowParam, Clock clockParam) {
    this.window = windowParam;
    this.clock = clockParam;
  }

  /** @return la confirmación con el tiempo mínimo por defecto y el reloj real */
  public static NoAiConfirmation defaults() {
    return new NoAiConfirmation(DEFAULT_MINUTES);
  }

  /** Registra una lectura del modo del curso. Cualquier respuesta que no sea
   * sin IA vuelve a empezar la cuenta.
   * @param course curso con intentos estacionados
   * @param mode modo que informó Cursos en esta pasada
   * @return {@code true} si sigue sin IA desde hace al menos el tiempo mínimo */
  public boolean confirms(UUID course, CourseAiMode mode) {
    if (mode != CourseAiMode.NO_AI) {
      firstSeen.remove(course);
      return false;
    }
    Instant now = clock.instant();
    Instant first = firstSeen.putIfAbsent(course, now);
    if (first == null) {
      LOG.info(
          "Curso {} informado sin IA: sus intentos en espera se cierran si sigue así en {} min",
          course,
          window.toMinutes());
      return false;
    }
    if (Duration.between(first, now).compareTo(window) < 0) {
      return false;
    }
    firstSeen.remove(course);
    return true;
  }
}
