package ar.edu.utn.frc.tup.piv.llm.infrastructure.agent;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Disyuntor de ráfagas y bucles de menciones (LLM-S18-H02/T3): ventana
 * deslizante en memoria por `thread_id`; más de 3 menciones en 10s abre el
 * circuito, rechaza las siguientes de ese hilo y loguea `LOOP_SUSPECTED`.
 * El circuito se cierra solo tras un período sin menciones (10 min por
 * defecto); las menciones rechazadas cuentan como actividad, así que un bucle
 * que sigue disparando queda pausado. Los hilos inactivos se liberan de
 * memoria. El estado es por instancia (ver riesgo multi-réplica, #4059). */
@Component
public class MentionLoopCircuitBreaker {

  /** Logger de esta clase. */
  private static final Logger LOG = LoggerFactory.getLogger(MentionLoopCircuitBreaker.class);

  /** Código de log estructurado emitido al detectar un posible bucle de
   * menciones. */
  public static final String CODE_LOOP_SUSPECTED = "LOOP_SUSPECTED";
  /** Cantidad máxima de menciones permitidas dentro de la ventana antes de
   * abrir el circuito. */
  public static final int DEFAULT_MAX_MENTIONS = 3;
  /** Ancho de la ventana deslizante en la que se cuentan las menciones. */
  public static final Duration DEFAULT_WINDOW_DURATION = Duration.ofSeconds(10);
  /** Tiempo sin menciones tras el cual un circuito abierto se cierra solo. */
  public static final Duration DEFAULT_OPEN_COOLDOWN = Duration.ofMinutes(10);

  /** Reloj usado para medir la ventana deslizante; inyectable para tests
   * deterministas. */
  private final Clock clock;
  /** Cantidad máxima de menciones permitidas dentro de la ventana antes de
   * abrir el circuito. */
  private final int maxAllowedMentions;
  /** Ancho de la ventana deslizante en la que se cuentan las menciones. */
  private final Duration windowDuration;
  /** Tiempo sin menciones tras el cual un circuito abierto se cierra solo. */
  private final Duration openCooldown;
  /** Inactividad tras la cual el estado de un hilo se libera de memoria. */
  private final Duration idleEviction;
  /** Última limpieza de hilos inactivos. */
  private volatile Instant lastSweep;

  /** Estado del disyuntor por hilo de conversación. */
  private final Map<String, ThreadWindowState> threadStates = new ConcurrentHashMap<>();

  /** @param maxAllowedMentionsParam cantidad máxima de menciones permitidas
   * @param windowSeconds ancho de la ventana deslizante, en segundos
   * @param openCooldownSeconds segundos sin menciones para cerrar el circuito */
  @Autowired
  public MentionLoopCircuitBreaker(
      @Value("${llm.agent.circuit-breaker.max-mentions:3}") int maxAllowedMentionsParam,
      @Value("${llm.agent.circuit-breaker.window-seconds:10}") long windowSeconds,
      @Value("${llm.agent.circuit-breaker.open-cooldown-seconds:600}") long openCooldownSeconds) {
    this(
        Clock.systemUTC(),
        maxAllowedMentionsParam,
        Duration.ofSeconds(windowSeconds),
        Duration.ofSeconds(openCooldownSeconds));
  }

  /** Construye el disyuntor con los límites por defecto. */
  public MentionLoopCircuitBreaker() {
    this(Clock.systemUTC(), DEFAULT_MAX_MENTIONS, DEFAULT_WINDOW_DURATION);
  }

  /** @param clockParam reloj a usar para medir la ventana deslizante */
  public MentionLoopCircuitBreaker(Clock clockParam) {
    this(clockParam, DEFAULT_MAX_MENTIONS, DEFAULT_WINDOW_DURATION);
  }

  /** @param clockParam reloj a usar para medir la ventana deslizante
   * @param maxAllowedMentionsParam cantidad máxima de menciones permitidas
   * @param windowDurationParam ancho de la ventana deslizante */
  public MentionLoopCircuitBreaker(Clock clockParam, int maxAllowedMentionsParam, Duration windowDurationParam) {
    this(clockParam, maxAllowedMentionsParam, windowDurationParam, DEFAULT_OPEN_COOLDOWN);
  }

  /** @param clockParam reloj a usar para medir la ventana deslizante
   * @param maxAllowedMentionsParam cantidad máxima de menciones permitidas
   * @param windowDurationParam ancho de la ventana deslizante
   * @param openCooldownParam tiempo sin menciones para cerrar el circuito */
  public MentionLoopCircuitBreaker(
      Clock clockParam,
      int maxAllowedMentionsParam,
      Duration windowDurationParam,
      Duration openCooldownParam) {
    this.clock = clockParam != null ? clockParam : Clock.systemUTC();
    this.maxAllowedMentions = maxAllowedMentionsParam > 0 ? maxAllowedMentionsParam : DEFAULT_MAX_MENTIONS;
    this.windowDuration = windowDurationParam != null ? windowDurationParam : DEFAULT_WINDOW_DURATION;
    this.openCooldown =
        openCooldownParam != null && !openCooldownParam.isNegative() && !openCooldownParam.isZero()
            ? openCooldownParam
            : DEFAULT_OPEN_COOLDOWN;
    this.idleEviction =
        openCooldown.compareTo(windowDuration) > 0 ? openCooldown : windowDuration;
    this.lastSweep = this.clock.instant();
  }

  /** Resultado tipificado de la evaluación de una mención por el disyuntor.
   * @param allowed si la mención es autorizada
   * @param circuitOpen si el circuito está abierto para el hilo
   * @param loopSuspected si esta evaluación disparó la apertura del circuito
   * @param mentionsInWindow cantidad de menciones registradas en la ventana
   * @param threadId identificador normalizado del hilo evaluado */
  public record EvaluationResult(
      boolean allowed,
      boolean circuitOpen,
      boolean loopSuspected,
      int mentionsInWindow,
      String threadId) { }

  /** Evalúa si una mención en un hilo está autorizada o debe ser rechazada por
   * disyuntor abierto.
   * @param threadId identificador del hilo de conversación
   * @return true si la mención es autorizada */
  public boolean allowMention(String threadId) {
    return evaluateMention(threadId).allowed();
  }

  /** Evalúa de forma exhaustiva la mención, retornando los detalles del estado
   * del circuito.
   * @param threadId identificador del hilo
   * @return EvaluationResult con el veredicto */
  public EvaluationResult evaluateMention(String threadId) {
    String key = (threadId != null && !threadId.isBlank()) ? threadId.trim() : "default";
    sweepIdleThreads();
    while (true) {
      ThreadWindowState state = threadStates.computeIfAbsent(key, k -> new ThreadWindowState());
      synchronized (state) {
        // La limpieza pudo liberar este estado entre computeIfAbsent y el lock.
        if (!state.evicted) {
          return evaluateLocked(key, state);
        }
      }
    }
  }

  /** Evalúa la mención con el lock del hilo tomado.
   * @param key identificador normalizado del hilo
   * @param state estado del hilo, ya bloqueado por el llamador
   * @return EvaluationResult con el veredicto */
  private EvaluationResult evaluateLocked(String key, ThreadWindowState state) {
    Instant now = clock.instant();
    Instant previous = state.lastSeen;
    state.lastSeen = now;

    // 1. Circuito abierto: se cierra solo si pasó el enfriamiento sin menciones
    if (state.circuitOpen) {
      if (previous != null && !now.isBefore(previous.plus(openCooldown))) {
        state.circuitOpen = false;
        state.timestamps.clear();
        LOG.info(
            "Circuito de menciones cerrado en hilo '{}' tras {}s sin menciones.",
            key,
            openCooldown.toSeconds());
      } else {
        LOG.warn("[LOOP_SUSPECTED] Mención rechazada en hilo '{}': circuito abierto.", key);
        return new EvaluationResult(false, true, false, state.timestamps.size(), key);
      }
    }

    // 2. Limpieza de marcas temporales fuera de la ventana deslizante
    Instant windowStart = now.minus(windowDuration);
    while (!state.timestamps.isEmpty() && state.timestamps.peekFirst().isBefore(windowStart)) {
      state.timestamps.pollFirst();
    }

    // 3. Evaluar umbral: si ya hay >= maxAllowedMentions dentro de la ventana,
    // esta nueva mención excede el límite (> 3 en menos de 10s)
    if (state.timestamps.size() >= maxAllowedMentions) {
      state.circuitOpen = true;
      int totalSuspected = state.timestamps.size() + 1;

      // Emisión de LOG estructurado con código LOOP_SUSPECTED (CA4 / Escenario 3)
      LOG.warn(
          "[{}] Posible bucle detectado en hilo '{}'. {} menciones en < {}s. Circuito abierto.",
          CODE_LOOP_SUSPECTED,
          key,
          totalSuspected,
          windowDuration.toSeconds());
      LOG.warn(
          "{{\"event\":\"LOOP_SUSPECTED\",\"code\":\"{}\",\"thread_id\":\"{}\",\"mentions_in_window\":{},\"window_seconds\":{}}}",
          CODE_LOOP_SUSPECTED,
          key,
          totalSuspected,
          windowDuration.toSeconds());

      return new EvaluationResult(false, true, true, totalSuspected, key);
    }

    // 4. Mención autorizada: se agrega la marca de tiempo a la ventana
    state.timestamps.addLast(now);
    return new EvaluationResult(true, false, false, state.timestamps.size(), key);
  }

  /** Libera los hilos sin menciones durante más que la ventana y el
   * enfriamiento; corre como mucho una vez por período de enfriamiento. */
  private void sweepIdleThreads() {
    Instant now = clock.instant();
    if (now.isBefore(lastSweep.plus(openCooldown))) {
      return;
    }
    lastSweep = now;
    Instant threshold = now.minus(idleEviction);
    for (Map.Entry<String, ThreadWindowState> entry : threadStates.entrySet()) {
      ThreadWindowState state = entry.getValue();
      synchronized (state) {
        if (state.lastSeen != null && state.lastSeen.isBefore(threshold)) {
          state.evicted = true;
          threadStates.remove(entry.getKey(), state);
        }
      }
    }
  }

  /** @return cantidad de hilos con estado en memoria (para observabilidad y
   *     tests) */
  public int trackedThreadCount() {
    return threadStates.size();
  }

  /** Consulta si el circuito está abierto para un hilo determinado.
   * @param threadId identificador del hilo
   * @return {@code true} si el circuito está abierto para ese hilo */
  public boolean isCircuitOpen(String threadId) {
    if (threadId == null || threadId.isBlank()) {
      return false;
    }
    ThreadWindowState state = threadStates.get(threadId.trim());
    if (state == null) {
      return false;
    }
    synchronized (state) {
      return state.circuitOpen;
    }
  }

  /** Retorna la cantidad de menciones registradas en la ventana deslizante
   * actual.
   * @param threadId identificador del hilo
   * @return cantidad de menciones vigentes en la ventana */
  public int getRecentMentionCount(String threadId) {
    if (threadId == null || threadId.isBlank()) {
      return 0;
    }
    ThreadWindowState state = threadStates.get(threadId.trim());
    if (state == null) {
      return 0;
    }
    synchronized (state) {
      Instant now = clock.instant();
      Instant windowStart = now.minus(windowDuration);
      while (!state.timestamps.isEmpty() && state.timestamps.peekFirst().isBefore(windowStart)) {
        state.timestamps.pollFirst();
      }
      return state.timestamps.size();
    }
  }

  /** Cierra el circuito y restablece el historial para un hilo (revisión de
   * docente/sistema).
   * @param threadId identificador del hilo a reiniciar */
  public void reset(String threadId) {
    if (threadId != null && !threadId.isBlank()) {
      ThreadWindowState state = threadStates.get(threadId.trim());
      if (state != null) {
        synchronized (state) {
          state.circuitOpen = false;
          state.timestamps.clear();
        }
      }
    }
  }

  /** Restablece el estado de todos los hilos (útil para pruebas o reinicio
   * general). */
  public void resetAll() {
    threadStates.clear();
  }

  /** Estado interno por hilo con marcas de tiempo y bandera del disyuntor. */
  private static final class ThreadWindowState {
    /** Marcas de tiempo de las menciones dentro de la ventana deslizante
     * vigente. */
    private final Deque<Instant> timestamps = new ArrayDeque<>();
    /** Si el circuito está actualmente abierto para este hilo. */
    private boolean circuitOpen;
    /** Última mención evaluada (aceptada o rechazada) en este hilo. */
    private Instant lastSeen;
    /** Si la limpieza ya liberó este estado del mapa. */
    private boolean evicted;
  }
}
