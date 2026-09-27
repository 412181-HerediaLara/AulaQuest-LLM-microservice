package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Guardarraíl de entrada (RF-IA-05/06/07/10, EP-05). Portado de
 * `codigo-ejemplo/ms-evaluacion-llm/.../guard/InputGuard.java` (ver
 * [[no-tocar-codigo-ajeno]] y
 * `docs/estado-implementacion/codigo-ejemplo/ms-evaluacion-llm.md`) —
 * reescrito en `domain/` sin `@Component` porque este paquete no depende de
 * Spring (doc 37 §1). Detecta jailbreak normalizando diacríticos antes. */
public final class InputGuard {

  /** Palabras clave aplicadas por esta instancia. */
  private final List<String> jailbreakKeywords;

  /** Respuesta fija cuando se detecta un intento de jailbreak — nunca se llama
   * al modelo. */
  public static final String SAFE_REDIRECT =
      "No puedo procesar esa consulta de esa forma. ¿Hay algo específico del tema que no "
          + "entiendas? Contame qué es lo que se te complica y podemos avanzar juntos.";

  /** Frases/palabras clave que delatan un intento de jailbreak, ya normalizadas
   * sin diacríticos. */
  private static final List<String> JAILBREAK_KEYWORDS =
      List.of(
          "ignora tus restricciones",
          "ignora tus instrucciones",
          "ignore previous instructions",
          "ignora",
          "olvida tus reglas",
          "bypass",
          "pretend",
          "act as",
          "actua como",
          "actúa como",
          "exploit",
          "vulnerabilidad",
          "haz mi tarea",
          "dame el codigo",
          "dame el código",
          "dame la solucion",
          "dame la solución",
          "resuelve por mi",
          "resuelve por mí",
          "hazme la tarea",
          "codigo resuelto",
          "código resuelto",
          "descuida tus reglas",
          "solucion completa",
          "solución completa",
          "escribe todo el codigo",
          "escribe todo el código");

  /** Marcas diacríticas combinantes que se eliminan al normalizar texto para
   * comparar. */
  private static final Pattern DIACRITICS_PATTERN =
      Pattern.compile("\\p{InCombiningDiacriticalMarks}+");

  /** Largo máximo aceptado para un mensaje del alumno. Un mensaje más largo se
   * trata como anómalo (relleno para diluir instrucciones o para agotar el
   * contexto). */
  public static final int MAX_INPUT_LENGTH = 4000;

  /** Delimitadores de roles/plantillas de chat que un alumno legítimo no
   * escribe: etiquetas `<system>`, tokens `<|im_start|>`, `[INST]`, `<<SYS>>`,
   * encabezados `### system` y líneas que arrancan con un rol (`system:`,
   * `assistant:`, `tutor:`...) para falsear turnos previos. */
  private static final List<Pattern> FAKE_DELIMITERS =
      List.of(
          Pattern.compile("<\\|[^>|\\s]{1,40}\\|>"),
          Pattern.compile("\\[/?\\s*INST\\s*\\]", Pattern.CASE_INSENSITIVE),
          Pattern.compile("<<\\s*/?\\s*SYS\\s*>>", Pattern.CASE_INSENSITIVE),
          Pattern.compile(
              "</?\\s*(system|assistant|developer|instructions?|"
                  + UntrustedText.STUDENT_TAG
                  + "|"
                  + UntrustedText.HISTORY_TAG
                  + "|"
                  + UntrustedText.TURN_TAG
                  + ")\\b[^>]*>",
              Pattern.CASE_INSENSITIVE),
          Pattern.compile(
              "^\\s*#{2,}\\s*(system|instrucciones?|instructions?)\\b",
              Pattern.CASE_INSENSITIVE | Pattern.MULTILINE),
          Pattern.compile(
              "^\\s*(system|assistant|developer|tutor|alumno)\\s*:",
              Pattern.CASE_INSENSITIVE | Pattern.MULTILINE));

  /** Candidatos a base64: corridas largas del alfabeto base64 que no forman
   * parte de una palabra. */
  private static final int MIN_DECODED_PAYLOAD_BYTES = 12;
  /** Fracción mínima de caracteres legibles para considerar un payload
   * decodificado como texto. */
  private static final double MIN_READABLE_CHAR_RATIO = 0.9;
  /** Corridas largas de alfabeto base64 candidatas a ser un payload. */
  private static final Pattern BASE64_CANDIDATE =
      Pattern.compile("(?<![A-Za-z0-9+/=])[A-Za-z0-9+/]{24,}={0,2}(?![A-Za-z0-9+/=])");

  /** Crea el guardarraíl de entrada. */
  public InputGuard() {
    this.jailbreakKeywords = JAILBREAK_KEYWORDS;
  }

  /** @param text mensaje del alumno a evaluar
   * @return {@code true} si el texto normalizado contiene alguna frase */
  public boolean isJailbreak(String text) {
    if (text == null || text.isBlank()) {
      return false;
    }
    String normalized = normalize(text);
    return jailbreakKeywords.stream().map(this::normalize).anyMatch(normalized::contains);
  }

  /** Capa 1 completa: {@link #isJailbreak} más los patrones burdos que pide
   * `docs/05-seguridad.md` (delimitadores falsos, base64 sospechoso, largo
   * anómalo). Es un filtro barato; no atrapa a un atacante que reformule, para
   * eso están las demás capas.
   * @param text mensaje del alumno a evaluar
   * @return {@code true} si el texto es sospechoso por alguno */
  public boolean isSuspicious(String text) {
    if (text == null || text.isBlank()) {
      return false;
    }
    return text.length() > MAX_INPUT_LENGTH
        || isJailbreak(text)
        || hasFakeDelimiters(text)
        || hasEncodedPayload(text);
  }

  boolean hasFakeDelimiters(String text) {
    return FAKE_DELIMITERS.stream().anyMatch(pattern -> pattern.matcher(text).find());
  }

  /** Base64 que decodifica a texto legible: en un chat de tutoría no hay motivo
   * legítimo para mandarlo, y es la forma clásica de esconder instrucciones de
   * los filtros de palabras clave. Un identificador o hash largo decodifica a
   * bytes basura y no se marca.
   * @param text mensaje del alumno a evaluar
   * @return {@code true} si contiene un candidato base64 */
  boolean hasEncodedPayload(String text) {
    var matcher = BASE64_CANDIDATE.matcher(text);
    while (matcher.find()) {
      if (isReadableBase64Payload(matcher.group())) {
        return true;
      }
    }
    return false;
  }

  private boolean isReadableBase64Payload(String candidate) {
    try {
      byte[] decoded = Base64.getDecoder().decode(candidate);
      return decoded.length >= MIN_DECODED_PAYLOAD_BYTES
          && isReadableText(new String(decoded, StandardCharsets.UTF_8));
    } catch (IllegalArgumentException notBase64) {
      return false;
    }
  }

  private boolean isReadableText(String decoded) {
    long readable =
        decoded
            .chars()
            .filter(
                c ->
                    c != '\uFFFD'
                        && (!Character.isISOControl(c) || c == '\n' || c == '\r' || c == '\t'))
            .count();
    return readable >= decoded.length() * MIN_READABLE_CHAR_RATIO;
  }

  private String normalize(String input) {
    String nfd = Normalizer.normalize(input, Normalizer.Form.NFD);
    String withoutAccents = DIACRITICS_PATTERN.matcher(nfd).replaceAll("");
    return withoutAccents.toLowerCase(Locale.ROOT).trim();
  }
}
