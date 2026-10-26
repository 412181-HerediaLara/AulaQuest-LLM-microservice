package ar.edu.utn.frc.tup.piv.llm.application.service;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/** Única fuente de verdad de la correlación ({@code requestId} y
 * {@code traceparent}) de los caminos sin request HTTP. Preserva el valor
 * válido y, si falta, lo deriva determinísticamente del {@code eventId} del
 * hecho: un reproceso conserva el mismo {@code requestId} y {@code trace-id}. */
@Component
public final class CorrelationFactory {

  /** Prefijo de la semilla del {@code trace-id} derivado. */
  static final String TRACE_SEED_PREFIX = "llm.kafka.trace.v1/";
  /** Prefijo de la semilla del {@code span-id} derivado. */
  static final String SPAN_SEED_PREFIX = "llm.kafka.span.v1/";
  /** Longitud máxima aceptada para un {@code X-Request-Id}. */
  static final int MAX_REQUEST_ID_LENGTH = 128;
  /** Cantidad de caracteres hexadecimales de un {@code trace-id} W3C. */
  private static final int TRACE_ID_HEX_LENGTH = 32;
  /** Cantidad de caracteres hexadecimales de un {@code span-id} W3C. */
  private static final int SPAN_ID_HEX_LENGTH = 16;
  /** Inicio del {@code trace-id} dentro de un {@code traceparent}. */
  private static final int TRACE_ID_START = 3;
  /** Fin del {@code trace-id} dentro de un {@code traceparent}. */
  private static final int TRACE_ID_END = TRACE_ID_START + TRACE_ID_HEX_LENGTH;
  /** Inicio del {@code span-id} dentro de un {@code traceparent}. */
  private static final int SPAN_ID_START = TRACE_ID_END + 1;
  /** Fin del {@code span-id} dentro de un {@code traceparent}. */
  private static final int SPAN_ID_END = SPAN_ID_START + SPAN_ID_HEX_LENGTH;
  /** {@code trace-id} W3C prohibido (todo ceros). */
  private static final String ZERO_TRACE_ID = "0".repeat(TRACE_ID_HEX_LENGTH);
  /** {@code span-id} W3C prohibido (todo ceros). */
  private static final String ZERO_SPAN_ID = "0".repeat(SPAN_ID_HEX_LENGTH);

  /** Patrón de un {@code traceparent} W3C versión 00 en minúsculas hex. */
  private final Pattern traceparentPattern;

  /** Crea la fábrica sin estado mutable. */
  public CorrelationFactory() {
    this.traceparentPattern = Pattern.compile("00-[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}");
  }

  /** Resuelve la correlación de un hecho: preserva los valores válidos y, si
   * faltan o son inválidos, los deriva de forma determinista del {@code eventId}.
   * @param requestId {@code X-Request-Id} de entrada, puede ser nulo o inválido
   * @param traceparent {@code traceparent} W3C de entrada, puede ser nulo o inválido
   * @param eventId identidad estable del hecho, semilla de la derivación
   * @return correlación con {@code requestId} y {@code traceparent} válidos */
  public Correlation resolve(String requestId, String traceparent, UUID eventId) {
    Objects.requireNonNull(eventId, "eventId");
    String resolvedRequestId = isValidRequestId(requestId) ? requestId : eventId.toString();
    String resolvedTraceparent =
        isValidTraceparent(traceparent) ? traceparent : deriveTraceparent(eventId);
    return new Correlation(resolvedRequestId, resolvedTraceparent);
  }

  /** @param requestId valor a validar
   * @return {@code true} si es un identificador de request aceptable */
  public static boolean isValidRequestId(String requestId) {
    return requestId != null && !requestId.isBlank() && requestId.length() <= MAX_REQUEST_ID_LENGTH;
  }

  /** @param traceparent valor a validar
   * @return {@code true} si es un {@code traceparent} W3C versión 00 con
   *     {@code trace-id} y {@code span-id} no nulos */
  public boolean isValidTraceparent(String traceparent) {
    if (traceparent == null || !traceparentPattern.matcher(traceparent).matches()) {
      return false;
    }
    return !ZERO_TRACE_ID.equals(traceparent.substring(TRACE_ID_START, TRACE_ID_END))
        && !ZERO_SPAN_ID.equals(traceparent.substring(SPAN_ID_START, SPAN_ID_END));
  }

  /** Deriva un {@code traceparent} W3C estable a partir del {@code eventId}: el
   * {@code trace-id} es el UUID nombre derivado de la semilla
   * {@code llm.kafka.trace.v1/eventId} y el {@code span-id} del mismo hecho.
   * @param eventId identidad estable del hecho
   * @return {@code traceparent} W3C válido y determinista */
  public static String deriveTraceparent(UUID eventId) {
    String traceId = hex(UUID.nameUUIDFromBytes((TRACE_SEED_PREFIX + eventId)
        .getBytes(StandardCharsets.UTF_8)));
    String spanId = hex(UUID.nameUUIDFromBytes((SPAN_SEED_PREFIX + eventId)
        .getBytes(StandardCharsets.UTF_8))).substring(0, SPAN_ID_HEX_LENGTH);
    return "00-" + traceId + "-" + spanId + "-01";
  }

  /** @param value UUID a convertir
   * @return su representación hexadecimal sin guiones */
  private static String hex(UUID value) {
    return value.toString().replace("-", "");
  }

  /** Correlación de transporte resuelta.
   * @param requestId identificador de request válido
   * @param traceparent trace context W3C válido */
  public record Correlation(String requestId, String traceparent) {
    /** Rechaza correlaciones incompletas antes de persistirlas. */
    public Correlation {
      Objects.requireNonNull(requestId, "requestId");
      Objects.requireNonNull(traceparent, "traceparent");
    }
  }
}
