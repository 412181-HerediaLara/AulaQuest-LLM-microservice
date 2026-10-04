package ar.edu.utn.frc.tup.piv.llm.infrastructure.agent;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Interceptor/Sanitizador de auto-menciones del agente (LLM-S18-H02 / T2).
 * <p>Regla de negocio (CA3): Si la respuesta generada por el LLM contiene
 * menciones textuales a `@agente` o `@agent` (por ejemplo, al citar un mensaje
 * previo del usuario o del chat), sanitiza la etiqueta neutralizando la
 * mención activa y adjunta el flag `suppress_reply_events: true` en los
 * metadatos para garantizar que chat-service no interprete la respuesta. */
@Component
public class AgentSelfMentionSanitizer {

  /** Patrón de automenciones aplicado por esta instancia. */
  private final Pattern selfMentionPattern;

  /** Logger de esta clase. */
  private static final Logger LOG = LoggerFactory.getLogger(AgentSelfMentionSanitizer.class);

  /** Clave de metadata que indica a chat-service que no debe interpretar la
   * respuesta como un nuevo disparador. */
  public static final String METADATA_KEY_SUPPRESS_REPLY_EVENTS = "suppress_reply_events";

  /** Menciones textuales al propio agente (`@agente` o `@agent`). También
   * neutraliza variantes que un parser de chat podría tomar como mención: la
   * arroba de ancho completo (U+FF20) o pequeña (U+FE6B), y caracteres
   * invisibles entre la arroba y el nombre (U+200B-U+200D, U+2060, U+FEFF). */
  private static final Pattern SELF_MENTION_PATTERN =
      Pattern.compile(
          "(?i)[@\\uFF20\\uFE6B][\\u200B-\\u200D\\u2060\\uFEFF]*(agente|agent)(\\b|(?=\\W|$))");

  /** Crea el sanitizador con el patrón de automenciones admitido. */
  public AgentSelfMentionSanitizer() {
    this.selfMentionPattern = SELF_MENTION_PATTERN;
  }

  /** Resultado inmutable del proceso de sanitización.
   * @param sanitizedText texto sanitizado
   * @param suppressReplyEvents si se debe suprimir el disparo de nuevos
   * @param selfMentionDetected si se detectó una auto-mención en el texto
   * @param metadata metadatos enriquecidos */
  public record SanitizationResult(
      String sanitizedText,
      boolean suppressReplyEvents,
      boolean selfMentionDetected,
      Map<String, Object> metadata) { }

  /** Comprueba si el texto contiene menciones textuales al agente
   * ("@agente" o "@agent").
   * @param text texto a inspeccionar
   * @return true si contiene auto-menciones */
  public boolean containsSelfMention(String text) {
    if (text == null || text.isBlank()) {
      return false;
    }
    return selfMentionPattern.matcher(text).find();
  }

  /** Sanitiza el texto reemplazando la mención activa `@agente` / `@agent` por
   * su forma neutra sin el prefijo `@` para que no sea parseada como mención
   * de chat.
   * @param text texto original
   * @return texto sanitizado */
  public String sanitizeText(String text) {
    if (text == null) {
      return null;
    }
    Matcher matcher = selfMentionPattern.matcher(text);
    // Reemplaza '@agente' -> 'agente' y '@agent' -> 'agent'
    return matcher.replaceAll("$1");
  }

  /** Inspecciona y procesa la salida de texto, retornando el resultado
   * sanitizado y el flag de supresión.
   * @param text texto generado por el LLM
   * @return SanitizationResult con texto sanitizado y flags correspondientes */
  public SanitizationResult sanitize(String text) {
    return sanitize(text, Collections.emptyMap());
  }

  /** Inspecciona y procesa la salida de texto junto con metadatos existentes.
   * @param text texto generado por el LLM
   * @param existingMetadata metadatos existentes a enriquecer
   * @return SanitizationResult con texto sanitizado */
  public SanitizationResult sanitize(String text, Map<String, Object> existingMetadata) {
    Map<String, Object> metadata = new LinkedHashMap<>();
    if (existingMetadata != null) {
      metadata.putAll(existingMetadata);
    }

    if (text == null) {
      return new SanitizationResult(null, false, false, Collections.unmodifiableMap(metadata));
    }

    boolean detected = containsSelfMention(text);
    if (detected) {
      LOG.debug(
          "Auto-mención detectada en salida de LLM. Aplicando sanitización y supresión de"
              + " eventos.");
      String cleanText = sanitizeText(text);
      metadata.put(METADATA_KEY_SUPPRESS_REPLY_EVENTS, true);
      return new SanitizationResult(cleanText, true, true, Collections.unmodifiableMap(metadata));
    }

    return new SanitizationResult(text, false, false, Collections.unmodifiableMap(metadata));
  }
}
