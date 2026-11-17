package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import ar.edu.utn.frc.tup.piv.llm.application.parameter.ParameterCache;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.ParameterCatalog;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Registro y control de cuotas diarias por alumno y función (HU LLM-S18-H01 ·
 * T5). */
@Component
public class QuotaRegistry {

  /** Clave de función para menciones al agente (@agente). */
  public static final String FUNCTION_AGENT = "agent";
  /** Clave de función para el tutor conversacional. */
  public static final String FUNCTION_TUTOR = "tutor";
  /** Clave de función para el chat 1 a 1 del agente con cada alumno. */
  public static final String FUNCTION_AGENT_CHAT = "agent_chat";
  /** Límite diario por defecto de preguntas al chat del agente. */
  static final int DEFAULT_AGENT_CHAT_DAILY_LIMIT = 40;
  /** Límite diario por defecto de menciones al @agente. */
  private static final int DEFAULT_AGENT_DAILY_LIMIT = 20;
  /** Límite diario por defecto de consultas al tutor conversacional. */
  private static final int DEFAULT_TUTOR_DAILY_LIMIT = 60;
  /** Límite diario aplicado a una función no registrada explícitamente. */
  private static final int FALLBACK_DAILY_LIMIT = 20;

  /** Límite diario por defecto (sin override) por función, en minúsculas. */
  private final Map<String, Integer> defaultLimits = new ConcurrentHashMap<>();
  /** Límites diarios particulares por alumno, indexados por función y luego por
   * studentId. */
  private final Map<String, Map<String, Integer>> customLimits = new ConcurrentHashMap<>();
  /** Consultas ya consumidas hoy, por clave función:alumno:fecha. */
  private final Map<String, Integer> usageCounters = new ConcurrentHashMap<>();
  /** Reloj del que se toma el día UTC y la próxima medianoche. */
  private final Clock clock;
  /** Último día UTC en que se resetearon los contadores. */
  private volatile LocalDate lastResetDate;
  /** Valores publicados por Backoffice; mandan sobre el configurado. */
  private final ParameterCache parameters;

  /** Registra las funciones conocidas con el reloj del sistema en UTC. */
  public QuotaRegistry() {
    this(Clock.systemUTC());
  }

  /** Constructor con reloj para pruebas.
   * @param clockParam reloj del que se deriva el día UTC y el Retry-After */
  public QuotaRegistry(Clock clockParam) {
    this(clockParam, DEFAULT_TUTOR_DAILY_LIMIT);
  }

  /** Cuota configurable, sin valores publicados por Backoffice.
   * @param clockParam reloj para día UTC y Retry-After
   * @param tutorDailyQuota cuota diaria configurable del tutor */
  public QuotaRegistry(Clock clockParam, int tutorDailyQuota) {
    this(clockParam, tutorDailyQuota, new ParameterCache(), DEFAULT_AGENT_CHAT_DAILY_LIMIT);
  }

  /** @param clockParam clock
   * @param tutorDailyQuota tutor quota
   * @param parametersParam published parameters */
  public QuotaRegistry(Clock clockParam, int tutorDailyQuota, ParameterCache parametersParam) {
    this(clockParam, tutorDailyQuota, parametersParam, DEFAULT_AGENT_CHAT_DAILY_LIMIT);
  }

  /** Registra funciones conocidas con cuota diaria configurable.
   * @param clockParam reloj para día UTC y Retry-After
   * @param tutorDailyQuota cuota diaria configurable del tutor
   * @param parametersParam valores publicados por Backoffice
   * @param agentChatDailyQuota daily chat quota */
  @Autowired
  public QuotaRegistry(
      Clock clockParam,
      @org.springframework.beans.factory.annotation.Value(
          "${llm.tutor.daily-quota:60}") int tutorDailyQuota,
      ParameterCache parametersParam,
      @org.springframework.beans.factory.annotation.Value(
          "${llm.agent.chat.daily-quota:40}") int agentChatDailyQuota) {
    this.clock = clockParam;
    this.parameters = parametersParam;
    this.lastResetDate = LocalDate.now(clockParam.withZone(ZoneOffset.UTC));
    registerFunction(FUNCTION_AGENT, DEFAULT_AGENT_DAILY_LIMIT);
    registerFunction(FUNCTION_TUTOR, tutorDailyQuota);
    registerFunction(FUNCTION_AGENT_CHAT, agentChatDailyQuota);
  }

  /** @param function clave de la función a registrar
   * @param defaultDailyLimit límite diario por defecto para alumnos sin
   *     override */
  public final void registerFunction(String function, int defaultDailyLimit) {
    defaultLimits.put(function.toLowerCase(java.util.Locale.ROOT), defaultDailyLimit);
  }

  /** Verifica que al alumno le quede cuota, sin descontarla: corta antes de
   * gastar en RAG cuando ya está agotada.
   * @param function función a verificar
   * @param studentId id del alumno
   * @throws QuotaExceededException si el alumno ya alcanzó su límite diario */
  public synchronized void ensureAvailable(String function, String studentId) {
    if (getRemaining(function, studentId) == 0) {
      throw exceeded(function);
    }
  }

  /** Arma el mismo 429 que da la cuota agotada, con su Retry-After; lo usa
   * también la repetición idempotente de una mención ya cortada (#6686).
   * @param function función cuya cuota se agotó
   * @return la excepción, lista para lanzar */
  public QuotaExceededException exceeded(String function) {
    long retryAfter = calculateSecondsUntilMidnightUtc();
    String fn = function.toLowerCase(java.util.Locale.ROOT);
    return new QuotaExceededException(fn, retryAfter, exceededMessage(fn, retryAfter));
  }

  /** Consume una unidad de cuota diaria del alumno para la función dada.
   * @param function función que consume cuota
   * @param studentId id del alumno
   * @return day charged in UTC
   * @throws QuotaExceededException si el alumno ya alcanzó su límite diario */
  public synchronized LocalDate consume(String function, String studentId) {
    checkDayRollover();
    String fn = function.toLowerCase(java.util.Locale.ROOT);
    int limit = resolveLimit(fn, studentId);
    String key = buildKey(fn, studentId);
    int current = usageCounters.getOrDefault(key, 0);

    if (current >= limit) {
      throw exceeded(fn);
    }

    usageCounters.put(key, current + 1);
    return lastResetDate;
  }

  /** Returns a charge only to the day on which it was made.
   * @param function quota function
   * @param studentId student
   * @param chargedDay day of the charge */
  public synchronized void release(String function, String studentId, LocalDate chargedDay) {
    checkDayRollover();
    if (lastResetDate.equals(chargedDay)) {
      String key = buildKey(function.toLowerCase(java.util.Locale.ROOT), studentId);
      usageCounters.computeIfPresent(key, (ignored, used) -> used > 1 ? used - 1 : null);
    }
  }

  /** @param function función a consultar
   * @param studentId id del alumno
   * @return consultas restantes hoy para ese alumno y función (nunca */
  public int getRemaining(String function, String studentId) {
    checkDayRollover();
    String fn = function.toLowerCase(java.util.Locale.ROOT);
    int limit = resolveLimit(fn, studentId);
    String key = buildKey(fn, studentId);
    int current = usageCounters.getOrDefault(key, 0);
    return Math.max(0, limit - current);
  }

  /** @param function función consultada
   * @param studentId id del alumno
   * @return el límite diario vigente del alumno en esa función */
  public synchronized int getLimit(String function, String studentId) {
    checkDayRollover();
    return resolveLimit(function.toLowerCase(java.util.Locale.ROOT), studentId);
  }

  /** Fija un límite diario particular para un alumno en una función, por encima
   * del default.
   * @param function función a la que aplica el override
   * @param studentId id del alumno
   * @param limit nuevo límite diario para ese alumno y función */
  public void setLimit(String function, String studentId, int limit) {
    customLimits
        .computeIfAbsent(function.toLowerCase(java.util.Locale.ROOT), k -> new ConcurrentHashMap<>())
        .put(studentId, limit);
  }

  /** Marca la cuota diaria de un alumno como agotada (uso
   * administrativo/pruebas).
   * @param function función cuya cuota se agota
   * @param studentId id del alumno */
  public void exhaustQuota(String function, String studentId) {
    String fn = function.toLowerCase(java.util.Locale.ROOT);
    int limit = resolveLimit(fn, studentId);
    usageCounters.put(buildKey(fn, studentId), limit);
  }

  /** Limpia todos los contadores de uso y los overrides de límite (uso en
   * pruebas). */
  public void resetAll() {
    usageCounters.clear();
    customLimits.clear();
  }

  private int resolveLimit(String function, String studentId) {
    Map<String, Integer> overrides = customLimits.get(function);
    if (overrides != null && overrides.containsKey(studentId)) {
      return overrides.get(studentId);
    }
    int configured = defaultLimits.getOrDefault(function, FALLBACK_DAILY_LIMIT);
    return FUNCTION_TUTOR.equals(function)
        ? parameters.published(ParameterCatalog.CHAT_DAILY_QUERIES_PER_STUDENT)
            .orElse(configured)
        : configured;
  }

  private String buildKey(String function, String studentId) {
    return function + ":" + studentId + ":" + lastResetDate;
  }

  private static String exceededMessage(String function, long retryAfter) {
    if (FUNCTION_AGENT.equals(function)) {
      return "Agotaste las consultas diarias del agente. Podés reintentar en "
          + retryAfter
          + " segundos.";
    }
    if (FUNCTION_AGENT_CHAT.equals(function)) {
      return "Llegaste al límite de preguntas de hoy al agente del curso. Podés volver a preguntar en "
          + retryAfter
          + " segundos.";
    }
    if (FUNCTION_TUTOR.equals(function)) {
      return "Agotaste las consultas diarias del tutor. Podés reintentar en "
          + retryAfter
          + " segundos.";
    }
    return "Alcanzaste tu límite diario de consultas para la función '" + function + "'.";
  }

  private void checkDayRollover() {
    LocalDate today = LocalDate.now(clock.withZone(ZoneOffset.UTC));
    if (!today.equals(lastResetDate)) {
      usageCounters.clear();
      lastResetDate = today;
    }
  }

  /** @return segundos restantes hasta la próxima medianoche UTC */
  public long calculateSecondsUntilMidnightUtc() {
    ZonedDateTime now = ZonedDateTime.now(clock.withZone(ZoneOffset.UTC));
    ZonedDateTime nextMidnight = now.toLocalDate().plusDays(1).atStartOfDay(ZoneOffset.UTC);
    return Math.max(1, Duration.between(now, nextMidnight).toSeconds());
  }
}
