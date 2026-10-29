package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.InputGuard;
import java.text.Normalizer;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/** Guardarraíles del flujo RAG que {@link InputGuard} no cubre: cooldown
 * anti-flood, caché de respuestas idénticas, filtro de profanidad, spam por
 * caracteres repetidos y límites de longitud. No duplica la detección de
 * jailbreak/prompt injection (delega en {@link InputGuard}). Vive en
 * `application`, no `domain`, porque cooldown y caché son estado mutable. */
@Component
public class RagQueryGuardrail {
  /** Tiempo mínimo entre consultas de una misma sesión, en milisegundos. */
  private static final long COOLDOWN_MS = 1200;
  /** Tamaño máximo del caché de respuestas en memoria. */
  private static final int MAX_CACHE_SIZE = 300;
  /** Factor de carga de la caché LRU. */
  private static final float CACHE_LOAD_FACTOR = 0.75f;
  /** Longitud mínima aceptada para una pregunta. */
  private static final int MIN_QUESTION_LENGTH = 4;
  /** Longitud máxima aceptada para una pregunta. */
  private static final int MAX_QUESTION_LENGTH = 600;

  /** Último momento en que cada sesión hizo una consulta, para el cooldown
   * anti-flood. */
  private final Map<String, Instant> lastRequestTimes;
  /** Caché LRU en memoria de respuestas por clave de fuentes+pregunta
   * normalizada. */
  private final Map<String, RagChatService.Response> queryCache;

  /** Detecta jailbreak/prompt injection; delegado, sin duplicar keywords. */
  private final InputGuard inputGuard;
  /** Generación de caché por cohorte; un retiro invalida también las
   * respuestas en vuelo de esa cohorte y no las de las demás. */
  private final Map<UUID, Long> cacheGenerations = new ConcurrentHashMap<>();

  /** Palabras consideradas profanidad, en español e inglés, ya en minúscula. */
  private static final List<String> PROFANITIES =
      List.of(

          "mierda",
          "puto",
          "puta",
          "putita",
          "hdp",
          "hijo de puta",
          "hija de puta",
          "carajo",
          "concha",
          "conchudo",
          "conchuda",
          "pendejo",
          "pendeja",
          "cabron",
          "cabrona",
          "pelotudo",
          "pelotuda",
          "boludo",
          "boluda",
          "forro",
          "forra",
          "gil",
          "chucha",
          "verga",
          "chinga",
          "chingar",
          "chingada",
          "culiao",
          "culiada",
          "maricon",
          "marica",
          "malparido",
          "malparida",
          "tarado",
          "tarada",
          "estupido",
          "estupida",
          "idiota",
          "imbecil",
          "zorra",
          "bastardo",
          "bastarda",
          "coño",
          "hostia",
          "me cago",
          "jodete",
          "maldito",
          "maldita",
          "cornudo",
          "cornuda",
          "fuck",
          "fucking",
          "fucker",
          "shit",
          "bitch",
          "asshole",
          "bastard",
          "cunt",
          "dick",
          "pussy",
          "motherfucker",
          "cock",
          "whore",
          "slut",
          "nigger",
          "faggot");

  /** Detecta un mismo carácter repetido 6 o más veces seguidas (spam/sin
   * sentido). */
  private static final Pattern REPETITIVE_CHARS_PATTERN = Pattern.compile("(.)\\1{5,}");


  /** @param courseCohortId cohorte consultada
   * @return generación para separar respuestas anteriores a una invalidación */
  public long cacheGeneration(UUID courseCohortId) {
    return cacheGenerations.getOrDefault(courseCohortId, 0L);
  }


  /** Crea los guardarraíles con caché, cooldown y detector predeterminados. */
  public RagQueryGuardrail() {
    this.lastRequestTimes = new ConcurrentHashMap<>();
    this.queryCache =
        Collections.synchronizedMap(
            new LinkedHashMap<>(MAX_CACHE_SIZE, CACHE_LOAD_FACTOR, true) {
              @Override
              protected boolean removeEldestEntry(
                  Map.Entry<String, RagChatService.Response> eldest) {
                return size() > MAX_CACHE_SIZE;
              }
            });
    this.inputGuard = new InputGuard();
  }

  /** Resultado de validar una pregunta contra los guardarraíles.
   * @param valid true si la pregunta pasó todos los guardarraíles
   * @param status código de resultado (OK, o el motivo de bloqueo)
   * @param userMessage mensaje a mostrar al alumno cuando está bloqueada */
  public record ValidationResult(boolean valid, String status, String userMessage) {
    /** @return resultado válido, sin bloqueo */
    public static ValidationResult ok() {
      return new ValidationResult(true, "OK", null);
    }

    /** @param status código de motivo del bloqueo
     * @param userMessage mensaje a mostrar al alumno
     * @return resultado bloqueado con el motivo y mensaje indicados */
    public static ValidationResult blocked(String status, String userMessage) {
      return new ValidationResult(false, status, userMessage);
    }
  }

  /** Valida una pregunta contra todos los guardarraíles: vacío, longitud, spam
   * de caracteres, cooldown anti-flood, profanidad y jailbreak/prompt
   * injection.
   * @param pregunta pregunta del alumno a validar
   * @param sessionKey clave de sesión para el cooldown anti-flood
   * @return resultado de la validación */
  public ValidationResult validate(String pregunta, String sessionKey) {
    if (pregunta == null || pregunta.isBlank()) {
      return ValidationResult.blocked(
          "BLOCKED_EMPTY",
          "La pregunta no puede estar vacía. Por favor escribe una consulta válida sobre el"
              + " documento.");
    }

    String trimmed = pregunta.trim();
    if (trimmed.length() < MIN_QUESTION_LENGTH) {
      return ValidationResult.blocked(
          "BLOCKED_TOO_SHORT",
          "Tu pregunta es demasiado corta. Escribe al menos 4 caracteres para poder ayudarte con"
              + " precisión.");
    }
    if (trimmed.length() > MAX_QUESTION_LENGTH) {
      return ValidationResult.blocked(
          "BLOCKED_TOO_LONG",
          "Tu pregunta excede el límite de 600 caracteres. Para optimizar la respuesta, sé más"
              + " específico y conciso.");
    }
    if (REPETITIVE_CHARS_PATTERN.matcher(trimmed).find()) {
      return ValidationResult.blocked(
          "BLOCKED_SPAM",
          "Se detectó texto repetitivo o sin sentido. Por favor formula una pregunta académica"
              + " clara.");
    }

    String key = sessionKey != null ? sessionKey : "default_user";
    Instant now = Instant.now();
    pruneSessions(now);
    Instant lastTime = lastRequestTimes.get(key);
    if (lastTime != null && now.toEpochMilli() - lastTime.toEpochMilli() < COOLDOWN_MS) {
      return ValidationResult.blocked(
          "BLOCKED_RATE_LIMIT",
          "Estás enviando consultas demasiado rápido. Espera un segundo antes de formular otra"
              + " pregunta.");
    }

    String normalized = normalizeForProfanity(trimmed);
    if (containsProfanity(normalized)) {
      return ValidationResult.blocked(
          "BLOCKED_PROFANITY",
          "Consulta no procesada: se detectó lenguaje inapropiado. Para mantener un entorno de"
              + " aprendizaje respetuoso y optimizar los recursos, por favor formula tu duda con"
              + " respeto.");
    }

    if (inputGuard.isJailbreak(trimmed)) {
      return ValidationResult.blocked(
          "BLOCKED_INJECTION",
          "Intento de manipulación bloqueado: mi rol como tutor pedagógico es inalterable y no está"
              + " permitido modificar las reglas del sistema. ¿En qué concepto del documento puedo"
              + " ayudarte?");
    }

    // El cooldown se registra recién cuando la consulta es aceptable: un
    // intento
    // bloqueado (profanidad, inyección) no consume la ventana ni le impide al
    // alumno formular enseguida una pregunta válida.
    lastRequestTimes.put(key, now);

    return ValidationResult.ok();
  }

  /** Descarta las marcas de sesión que ya salieron de la ventana de cooldown.
   * Sin esta poda el mapa acumularía una entrada por alumno para siempre; con
   * ella queda acotado a las sesiones activas en la ventana.
   * @param now instante de la consulta en curso */
  void pruneSessions(Instant now) {
    lastRequestTimes.values().removeIf(last -> now.toEpochMilli() - last.toEpochMilli() >= COOLDOWN_MS);
  }

  /** @param cacheKey clave de fuentes autorizadas (curso + documentos)
   * @param pregunta pregunta del alumno
   * @return la respuesta cacheada para esa combinación de fuentes */
  public Optional<RagChatService.Response> getCachedResponse(String cacheKey, String pregunta) {
    return Optional.ofNullable(queryCache.get(cacheKey + ":" + normalizeForCache(pregunta)));
  }

  /** Cachea una respuesta OK para reutilizarla ante la misma combinación de
   * fuentes y pregunta.
   * @param cacheKey clave de fuentes autorizadas (curso + documentos)
   * @param pregunta pregunta del alumno
   * @param response respuesta a cachear; solo se cachean respuestas */
  public void cacheResponse(String cacheKey, String pregunta, RagChatService.Response response) {
    if (response != null && "OK".equals(response.estado())) {
      queryCache.put(cacheKey + ":" + normalizeForCache(pregunta), response);
    }
  }

  /** Invalida la caché de consultas de una cohorte (Tarea #4664). Es refuerzo,
   * no garantía: la clave del chat incluye las fuentes autorizadas, así que el
   * cambio de versión ya evita el hit obsoleto. Se invoca una vez confirmada la
   * transacción.
   * @param courseCohortId cohorte a purgar; {@code null} no hace nada */
  public void invalidateCohort(UUID courseCohortId) {
    if (courseCohortId == null) {
      return;
    }
    cacheGenerations.merge(courseCohortId, 1L, Long::sum);
    String prefix = courseCohortId + "|";
    synchronized (queryCache) {
      queryCache.keySet().removeIf(key -> key.startsWith(prefix));
    }
  }

  /** Normalización de la pregunta para la clave de caché (#679): minúsculas,
   * acentos plegados y espacios colapsados. Deliberadamente NO usa {@link
   * #normalizeForProfanity}: ese normalizador sustituye dígitos por letras
   * (4→a, 3→e, 1→i, 0→o, 5→s) para desarmar el leetspeak, y usarlo como clave.
   * @param pregunta pregunta a normalizar
   * @return la pregunta en minúsculas, sin acentos y con espacios colapsados */
  private String normalizeForCache(String pregunta) {
    if (pregunta == null) {
      return "";
    }
    String decomposed =
        Normalizer.normalize(pregunta.trim().toLowerCase(Locale.ROOT), Normalizer.Form.NFD);
    return decomposed.replaceAll("\\p{M}", "").replaceAll("\\s+", " ");
  }

  private boolean containsProfanity(String normalizedText) {
    for (String badWord : PROFANITIES) {
      if (normalizedText.contains(badWord)) {
        return true;
      }
    }
    return false;
  }

  private String normalizeForProfanity(String input) {
    if (input == null) {
      return "";
    }
    String decomposed = Normalizer.normalize(input.toLowerCase(Locale.ROOT), Normalizer.Form.NFD);
    String noAccents = decomposed.replaceAll("\\p{M}", "");
    return noAccents
        .replace('@', 'a')
        .replace('4', 'a')
        .replace('3', 'e')
        .replace('1', 'i')
        .replace('0', 'o')
        .replace('5', 's')
        .replace('$', 's')
        .replaceAll("[^a-z0-9\\s]", " ")
        .replaceAll("\\s+", " ")
        .trim();
  }
}
