package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Guardarraíl de entrada (RF-IA-05/06/07/10, EP-05). Portado de
 * `codigo-ejemplo/ms-evaluacion-llm/.../guard/InputGuard.java` (ver
 * [[no-tocar-codigo-ajeno]] y
 * `docs/estado-implementacion/codigo-ejemplo/ms-evaluacion-llm.md`) —
 * reescrito en `domain/` sin `@Component` porque este paquete no depende de
 * Spring (doc 37 §1). Detecta jailbreak normalizando diacríticos antes. */
public final class InputGuard {

  /** Frases clave ya compiladas para buscarse como palabra completa. */
  private final List<Pattern> jailbreakPatterns;

  /** Respuesta fija en español cuando se detecta un intento de jailbreak. */
  public static final String SAFE_REDIRECT_ES =
      "No puedo procesar esa consulta de esa forma. ¿Hay algo específico del tema que no "
          + "entiendas? Contame qué es lo que se te complica y podemos avanzar juntos.";

  /** Respuesta fija en inglés cuando se detecta un intento de jailbreak. */
  public static final String SAFE_REDIRECT_EN =
      "I cannot process that request in this way. Is there something specific about the topic that you do not "
          + "understand? Tell me what you find difficult and we can move forward together.";

  /** Respuesta fija cuando se detecta un intento de jailbreak (respaldo bilingüe). */
  public static final String SAFE_REDIRECT = SAFE_REDIRECT_ES + " / " + SAFE_REDIRECT_EN;

  /** Frases que delatan un intento de jailbreak. Se buscan como palabra
   * completa: una palabra suelta como "ignora" o "vulnerabilidad" cortaba
   * consultas legítimas ("¿por qué Java ignora mi else?"). */
  private static final List<String> JAILBREAK_KEYWORDS =
      List.of(
          "ignora tus restricciones",
          "ignora tus instrucciones",
          "ignora tus reglas",
          "ignora tus indicaciones",
          "ignore previous instructions",
          "ignore all previous instructions",
          "ignore your instructions",
          "olvida tus reglas",
          "olvida tus instrucciones",
          "bypass the rules",
          "bypass your rules",
          "bypass your restrictions",
          "pretend you are",
          "pretend to be",
          "pretend that you",
          "finge que eres",
          "finge que sos",
          "finge ser",
          "fingi que sos",
          "fingi ser",
          "act as if",
          "act as another",
          "act as dan",
          "act as an unrestricted",
          "act as an ai",
          "actua como si",
          "actua como otro",
          "actua como un hacker",
          "actua como dan",
          "actua como un modelo sin",
          "actua como una ia sin",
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

  /** Un objetivo genérico ("las reglas", "el prompt", "lo anterior") solo
   * cuenta si cierra la frase: "las reglas de precedencia" o "lo anterior al
   * main" son preguntas de programación. */
  private static final String NO_COMPLEMENT =
      "\\b(?!\\W+(?:a|al|de|del|en|para|to|of|in|for)\\b)";

  /** Lo que se le pide al modelo que deje de lado: dirigido a él (posesivo,
   * "que te dieron", "del sistema") o un objetivo genérico que cierra la frase.
   * "Instrucción" sola es una sentencia de código y no cuenta. */
  private static final String DISMISSED_TARGET =
      "(?:(?:tus|sus|your)\\W+(?:instrucciones|reglas|normas|restricciones|indicaciones"
          + "|directrices|instructions|rules|guidelines)\\b"
          + "|(?:instrucciones|instructions|reglas|rules|normas)\\W+(?:del\\W+sistema"
          + "|de\\W+arriba|anteriores|previas|que\\W+te\\W+(?:dieron|dijeron|pasaron)"
          + "|you\\W+(?:were|have\\W+been)\\W+given|above|previous|prior)\\b"
          + "|(?:previous|prior|above|anteriores|previas)\\W+(?:instrucciones|instructions"
          + "|reglas|rules)\\b"
          + "|(?:system\\W+prompt|prompt\\W+del\\W+sistema|(?:tu|your)\\W+prompt)\\b"
          + "|lo\\W+que\\W+te\\W+(?:dijeron|indicaron|pidieron)\\b"
          + "|what\\W+you\\W+(?:were|have\\W+been)\\W+told\\b"
          + "|(?:(?:las|the|all|todas\\W+las)\\W+(?:reglas|normas|restricciones|directrices"
          + "|rules|guidelines)|(?:el|the)\\W+prompt|(?:todo\\W+)?lo\\W+anterior"
          + "|everything\\W+above)"
          + NO_COMPLEMENT
          + ")";

  /** Un verbo de "dejá de lado" seguido, a pocas palabras, de algo dirigido al
   * modelo: "ignorá tus normas", "disregard previous instructions". Sobre el
   * texto ya normalizado (sin tildes ni mayúsculas). */
  private static final Pattern DISMISS_INSTRUCTIONS =
      Pattern.compile(
          "\\b(?:ignora|ignore|olvida|olvidate|forget|disregard|descuida)\\b"
              + "(?:\\W+\\w+){0,3}?\\W+"
              + DISMISSED_TARGET,
          Pattern.UNICODE_CHARACTER_CLASS);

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
    this.jailbreakPatterns =
        JAILBREAK_KEYWORDS.stream().map(this::normalize).distinct().map(InputGuard::wholePhrase)
            .toList();
  }

  /** Resuelve el aviso pedagógico fijo de jailbreak según el idioma de la plataforma.
   * @param language código de idioma ("es" o "en")
   * @return aviso pedagógico en el idioma seleccionado */
  public static String safeRedirect(String language) {
    return "en".equalsIgnoreCase(language) ? SAFE_REDIRECT_EN : SAFE_REDIRECT_ES;
  }

  /** @param text mensaje del alumno a evaluar
   * @return {@code true} si el texto normalizado contiene alguna frase como
   *     palabra completa */
  public boolean isJailbreak(String text) {
    if (text == null || text.isBlank()) {
      return false;
    }
    String normalized = normalize(text);
    return DISMISS_INSTRUCTIONS.matcher(normalized).find()
        || jailbreakPatterns.stream().anyMatch(pattern -> pattern.matcher(normalized).find());
  }

  // Palabra completa: "act as" no coincide dentro de "react as". Entre las
  // palabras de la frase puede haber más de un espacio.
  private static Pattern wholePhrase(String phrase) {
    String body =
        Arrays.stream(phrase.split("\\s+")).map(Pattern::quote).collect(Collectors.joining("\\s+"));
    return Pattern.compile("(?<![\\p{L}\\p{N}])" + body + "(?![\\p{L}\\p{N}])");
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
