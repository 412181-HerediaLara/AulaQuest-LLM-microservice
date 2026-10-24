package ar.edu.utn.frc.tup.piv.llm.configuration;

import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Correlación extremo a extremo entre HTTP y Kafka ({@code
 * .skill-hub/llm-service-kafka-contract.md}: todo mensaje lleva {@code
 * traceparent} W3C válido y {@code X-Request-Id}, siempre como headers). Valida
 * lo recibido y genera el {@code traceparent} de lo que se publica: hijo del
 * entrante (mismo trace-id, parent-id nuevo) o raíz si no hubo uno. */
public final class TraceContext {

  /** Clave del MDC con el request id de la operación en curso. */
  public static final String REQUEST_ID_MDC_KEY = "requestId";
  /** Clave del MDC con el {@code traceparent} W3C completo recibido. */
  public static final String TRACEPARENT_MDC_KEY = "traceparent";
  /** Clave del MDC con la cohorte propietaria (partición de logs, HU #4008 #4012). */
  public static final String COURSE_COHORT_ID_MDC_KEY = "course_cohort_id";
  /** Largo máximo de un {@code X-Request-Id}: el de las columnas {@code
   * request_id} del outbox y de la auditoría (V1, V35). */
  public static final int MAX_REQUEST_ID_LENGTH = 200;

  /** Controles y separadores de línea que pueden inyectar entradas en logs o headers. */
  private static final Pattern REQUEST_ID_CONTROLS = Pattern.compile("[\\p{Cc}\\p{Zl}\\p{Zp}]");

  /** {@code version-traceid-parentid-flags} en hexadecimal minúscula (W3C
   * Trace Context, nivel 1). */
  private static final Pattern TRACEPARENT =
      Pattern.compile("^([0-9a-f]{2})-([0-9a-f]{32})-([0-9a-f]{16})-([0-9a-f]{2})$");
  /** Versión reservada como inválida por la especificación. */
  private static final String INVALID_VERSION = "ff";
  /** Versión que emite este servicio. */
  private static final String VERSION = "00";
  /** Flags de un trace raíz: muestreado. */
  private static final String SAMPLED = "01";
  /** Bytes del trace-id (32 dígitos hex). */
  private static final int TRACE_ID_BYTES = 16;
  /** Bytes del parent-id (16 dígitos hex). */
  private static final int PARENT_ID_BYTES = 8;
  /** Grupo del trace-id en {@link #TRACEPARENT}. */
  private static final int TRACE_ID_GROUP = 2;
  /** Grupo del parent-id en {@link #TRACEPARENT}. */
  private static final int PARENT_ID_GROUP = 3;
  /** Grupo de los flags en {@link #TRACEPARENT}. */
  private static final int FLAGS_GROUP = 4;
  /** Fuente de ids aleatorios. */
  private static final SecureRandom RANDOM = new SecureRandom();
  /** Codificador hexadecimal en minúscula. */
  private static final HexFormat HEX = HexFormat.of();

  private TraceContext() { }

  /** @param previous contexto del hilo antes de procesar el trabajo */
  public static void restoreMdc(Map<String, String> previous) {
    if (previous == null) {
      org.slf4j.MDC.clear();
    } else {
      org.slf4j.MDC.setContextMap(previous);
    }
  }

  /** @param key clave del MDC a restablecer
   * @param previous valor que tenía antes de procesar el trabajo, o null */
  public static void restoreMdc(String key, String previous) {
    if (previous == null) {
      org.slf4j.MDC.remove(key);
    } else {
      org.slf4j.MDC.put(key, previous);
    }
  }

  /** @param traceparent valor recibido, puede ser null
   * @return true si es un {@code traceparent} W3C bien formado, con versión
   * distinta de {@code ff} y trace-id/parent-id no nulos (todo ceros) */
  public static boolean isValidTraceparent(String traceparent) {
    if (traceparent == null) {
      return false;
    }
    Matcher parts = TRACEPARENT.matcher(traceparent);
    return parts.matches()
        && !INVALID_VERSION.equals(parts.group(1))
        && !isAllZeros(parts.group(TRACE_ID_GROUP))
        && !isAllZeros(parts.group(PARENT_ID_GROUP));
  }

  /** @param requestId valor recibido, puede ser null
   * @return true si no está en blanco ni contiene controles o separadores de
   *     línea, y entra en {@link #MAX_REQUEST_ID_LENGTH} */
  public static boolean isValidRequestId(String requestId) {
    return requestId != null
        && !requestId.isBlank()
        && requestId.length() <= MAX_REQUEST_ID_LENGTH
        && !REQUEST_ID_CONTROLS.matcher(requestId).find();
  }

  /** @param parent {@code traceparent} de la operación que origina el evento,
   * puede ser null o inválido
   * @return un hijo de {@code parent} (mismo trace-id y flags, parent-id
   * nuevo), o un {@code traceparent} raíz si {@code parent} no es válido */
  public static String childOf(String parent) {
    if (!isValidTraceparent(parent)) {
      return newRoot();
    }
    Matcher parts = TRACEPARENT.matcher(parent);
    parts.matches();
    return VERSION
        + "-"
        + parts.group(TRACE_ID_GROUP)
        + "-"
        + randomHex(PARENT_ID_BYTES)
        + "-"
        + parts.group(FLAGS_GROUP);
  }

  /** @return un {@code traceparent} raíz nuevo, muestreado */
  public static String newRoot() {
    return VERSION + "-" + randomHex(TRACE_ID_BYTES) + "-" + randomHex(PARENT_ID_BYTES) + "-"
        + SAMPLED;
  }

  private static String randomHex(int bytes) {
    byte[] id = new byte[bytes];
    do {
      RANDOM.nextBytes(id);
    } while (isAllZeros(HEX.formatHex(id)));
    return HEX.formatHex(id);
  }

  private static boolean isAllZeros(String hex) {
    return hex.chars().allMatch(c -> c == '0');
  }
}
