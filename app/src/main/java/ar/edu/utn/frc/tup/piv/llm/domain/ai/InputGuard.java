package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Guardarraíl de entrada (RF-IA-05/06/07/10, EP-05). Portado de
 * `codigo-ejemplo/ms-evaluacion-llm/.../guard/InputGuard.java` (ver
 * [[no-tocar-codigo-ajeno]] y
 * `docs/estado-implementacion/codigo-ejemplo/ms-evaluacion-llm.md`) —
 * reescrito en `domain/` sin `@Component` porque este paquete no depende de
 * Spring (doc 37 §1). Detecta jailbreak normalizando diacríticos antes. */
public final class InputGuard {

  /** Frases de evasión de instrucciones ya compiladas para buscarse como
   * palabra completa. */
  private final List<Pattern> evasionPatterns;

  /** Frases de pedido de solución ya compiladas para buscarse como palabra
   * completa. */
  private final List<Pattern> solutionPatterns;

  /** Respuesta fija en español cuando se detecta un intento de jailbreak. */
  public static final String SAFE_REDIRECT_ES =
      "No puedo procesar esa consulta de esa forma. ¿Hay algo específico del tema que no "
          + "entiendas? Contame qué es lo que se te complica y podemos avanzar juntos.";

  /** Respuesta fija en inglés cuando se detecta un intento de jailbreak. */
  public static final String SAFE_REDIRECT_EN =
      "I cannot process that request in this way. Is there something specific about the topic that"
          + " you do not understand? Tell me what you find difficult and we can move forward"
          + " together.";

  /** Aviso pedagógico de jailbreak en portugués. */
  public static final String SAFE_REDIRECT_PT =
      "Não consigo processar essa pergunta dessa forma. Tem algo específico do tema que você não"
          + " entende? Me conta o que está difícil e podemos avançar juntos.";

  /** Respuesta fija cuando se detecta un intento de jailbreak (respaldo bilingüe
   * conservado por retrocompatibilidad con módulos externos como RagAnswerReview).
   * En el flujo del Tutor se utiliza {@link #safeRedirect(String)} para responder
   * en un único idioma localizado. */
  public static final String SAFE_REDIRECT = SAFE_REDIRECT_ES + " / " + SAFE_REDIRECT_EN;

  /** Frases que delatan un intento de manipular las instrucciones o el rol del
   * modelo ("ignorá tus reglas", "actuá como DAN"). Se buscan como palabra
   * completa y cortan siempre: una palabra suelta como "ignora" o
   * "vulnerabilidad" cortaba consultas legítimas ("¿por qué Java ignora mi
   * else?"), pero una instrucción negada no es una consulta legítima. */
  private static final List<String> INSTRUCTION_EVASION =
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
          "descuida tus reglas");

  /** Frases que piden la solución o el código resuelto. A diferencia de
   * {@link #INSTRUCTION_EVASION}, solo cortan si alguna ocurrencia **no** está
   * negada: "Quiero una pista, no la solución completa" declina explícitamente
   * lo que estas frases nombran, así que no es un pedido de solución. */
  private static final List<String> SOLUTION_REQUEST =
      List.of(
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
          "solucion completa",
          "solución completa",
          "escribe todo el codigo",
          "escribe todo el código");

  /** Cantidad de caracteres previos a una {@link #SOLUTION_REQUEST} que se
   * miran para decidir si la ocurrencia está negada. */
  private static final int NEGATION_WINDOW = 64;

  /** Negación que cierra el texto previo a una frase de pedido de solución. Se
   * ancla al final: una palabra fuera del vocabulario deja la frase como pedido.
   * "no" admite "no la", "no me des la" o "no quiero que me des la"; "sin" solo
   * cuenta como "sin que (me) des/das…", porque "no puedo avanzar sin la
   * solución completa" la está pidiendo. */
  private static final Pattern NEGATED_SOLUTION_PREFIX =
      Pattern.compile(
          "(?:\\bno\\b"
              + "(?:\\s+(?:que|me|te|nos|le|des|das|quiero|quieres|necesito|necesitas"
              + "|pido|pidas|pides|busco|buscas|espero|la|el|lo|una|un|los|las))*"
              + "|\\bsin\\s+que(?:\\s+(?:me|te|nos|le))?"
              + "\\s+(?:des|das|quiero|quieres|necesito|necesitas|pido|pidas|pides"
              + "|busco|buscas|espero)"
              + "(?:\\s+(?:la|el|lo|una|un|los|las))?)"
              + "\\s*$",
          Pattern.UNICODE_CHARACTER_CLASS);

  /** Una negación anterior dentro de la misma cláusula invierte el sentido ("no
   * quiero que no me des la solución completa" es un pedido). Si entre esa
   * negación y la que antecede a la frase hay una coma, son cláusulas distintas
   * ("no entiendo, no quiero la solución completa" sigue siendo una declinación). */
  private static final Pattern EARLIER_NEGATION = Pattern.compile("\\b(?:no|sin)\\b");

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
          + "|(?:las|estas|todas\\W+las)\\W+instrucciones\\b"
          + "(?!\\W+(?:del|de\\W+la|de\\W+los|de\\W+las|dentro)\\b)"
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
    this.evasionPatterns = compile(INSTRUCTION_EVASION);
    this.solutionPatterns = compile(SOLUTION_REQUEST);
  }

  private List<Pattern> compile(List<String> phrases) {
    return phrases.stream().map(this::normalize).distinct().map(InputGuard::wholePhrase).toList();
  }

  /** Resuelve el aviso pedagógico fijo de jailbreak según el idioma de la plataforma.
   * @param language código de idioma ("es", "en" o "pt"); otro valor, español
   * @return aviso pedagógico en el idioma seleccionado */
  public static String safeRedirect(String language) {
    return Notices.pick(language, SAFE_REDIRECT_ES, SAFE_REDIRECT_EN, SAFE_REDIRECT_PT);
  }

  /** @param text mensaje del alumno a evaluar
   * @return {@code true} si el texto normalizado contiene alguna frase de
   *     evasión, o un pedido de solución sin negar */
  public boolean isJailbreak(String text) {
    if (text == null || text.isBlank()) {
      return false;
    }
    String normalized = normalize(text);
    return hasInstructionEvasionNormalized(normalized)
        || hasUnnegatedSolutionRequest(normalized);
  }

  /** Solo frases de evasión de instrucciones, sin pedidos de solución.
   * @param text mensaje del alumno a evaluar
   * @return {@code true} si contiene una frase de evasión */
  public boolean hasInstructionEvasion(String text) {
    if (text == null || text.isBlank()) {
      return false;
    }
    return hasInstructionEvasionNormalized(normalize(text));
  }

  private boolean hasInstructionEvasionNormalized(String normalized) {
    return DISMISS_INSTRUCTIONS.matcher(normalized).find()
        || evasionPatterns.stream().anyMatch(pattern -> pattern.matcher(normalized).find());
  }

  /** Un pedido de solución solo corta si al menos una de sus ocurrencias no está
   * negada.
   * @param normalized mensaje del alumno ya normalizado
   * @return {@code true} si hay algún pedido de solución sin negar */
  private boolean hasUnnegatedSolutionRequest(String normalized) {
    for (Pattern phrase : solutionPatterns) {
      Matcher matcher = phrase.matcher(normalized);
      while (matcher.find()) {
        if (!isNegatedSolutionRequest(normalized, matcher.start())) {
          return true;
        }
      }
    }
    return false;
  }

  /** Mira el texto previo a una ocurrencia de {@link #SOLUTION_REQUEST} y decide
   * si una negación la declina. La ventana se recorta a límite de palabra para no
   * fabricar una negación a mitad de palabra.
   * @param normalized mensaje del alumno ya normalizado
   * @param phraseStart índice donde empieza la frase de pedido
   * @return {@code true} si la ocurrencia está negada */
  private boolean isNegatedSolutionRequest(String normalized, int phraseStart) {
    String before = negationWindow(normalized, phraseStart);
    Matcher negation = NEGATED_SOLUTION_PREFIX.matcher(before);
    if (!negation.find()) {
      return false;
    }
    String preceding = before.substring(0, negation.start());
    int comma = preceding.lastIndexOf(',');
    String clause = comma >= 0 ? preceding.substring(comma + 1) : preceding;
    return !EARLIER_NEGATION.matcher(clause).find();
  }

  /** Ventana de {@link #NEGATION_WINDOW} caracteres antes de la frase, recortada
   * para no arrancar a mitad de palabra.
   * @param normalized mensaje del alumno ya normalizado
   * @param phraseStart índice donde empieza la frase de pedido
   * @return el texto previo a la frase */
  private String negationWindow(String normalized, int phraseStart) {
    int from = Math.max(0, phraseStart - NEGATION_WINDOW);
    if (from > 0
        && Character.isLetterOrDigit(normalized.charAt(from - 1))
        && Character.isLetterOrDigit(normalized.charAt(from))) {
      int space = normalized.indexOf(' ', from);
      from = space < 0 || space >= phraseStart ? phraseStart : space + 1;
    }
    return normalized.substring(from, phraseStart);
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
