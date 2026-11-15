package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import java.text.Normalizer;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Entiende la pregunta con reglas de palabras clave: no usa ningún modelo.
 */
final class HelpQuestionAnalyzer {

  /** Clave de funcionalidad escrita en el mensaje. */
  private static final Pattern FEATURE_KEY = Pattern.compile("\\b(\\d{1,3}\\.\\d{1,3})\\b");

  /** Frases de quien pide ver qué puede hacer. */
  private static final Pattern EXPLORATION = Pattern.compile(
      "\\b(que puedo hacer|que funciones|que funcionalidades|que temas|que opciones|que ofrece"
          + "|que hay disponible|indice|por donde empiezo)");

  /** Solicitudes explícitas del índice general. */
  private static final Pattern ALL_AREAS = Pattern.compile(
      "\\b(cuales son (todas )?las areas|que areas hay|mostrame (todas )?las areas|que temas hay)\\b");

  /** Palabras clave por apartado, en orden de prioridad. */
  private static final Map<HelpBlockType, Pattern> KEYWORDS = new LinkedHashMap<>();

  /** Raíces de límites, borrado o reversibilidad (errores si no es "cómo"). */
  private static final Pattern WEAK_ERRORS = Pattern.compile(
      "\\b(deshac|revert|elimin|borr|limite|maximo|reversible)");

  /** Palabras que anteceden a un número de funcionalidad ("la 12.2"). */
  private static final Pattern KEY_PREFIX = Pattern.compile(
      "(?:^|\\s)(?:funcionalidad|opcion|punto|seccion|item|numero|nro|la|el|ver)$");

  /** Palabras de enlace y de intención: no nombran un tema. */
  private static final Set<String> NOISE = Set.of(
      "y", "o", "si", "me", "da", "de", "del", "la", "el", "lo", "los", "las", "un", "una", "unos", "unas",
      "que", "en", "es", "se", "a", "por", "para", "con", "sin", "no", "mi", "te", "le", "esto", "eso", "ese",
      "esa", "aca", "ahi", "tambien", "mas", "puedo", "puede", "puedes", "hay", "hago", "hacer", "hacerlo",
      "como", "donde", "cuando", "cual", "quien", "pasa", "pasos", "paso", "despues", "luego", "ahora",
      "entonces", "pero", "tengo", "quiero", "necesito", "sale", "aparece", "dice", "ocurre", "sucede", "dar", "dan",
      "tiene", "tienen", "ser", "estar", "salir", "aparecer", "mostrar");

  /** Raíces de palabras de intención: errores y reversibilidad. */
  private static final String[] NOISE_STEMS = {"error", "fall", "problem", "deshac", "revert", "elimin", "borr",
      "encuentr", "ubic", "acced", "requisit", "condicion", "regla", "concept", "resultad", "funcion", "limit",
      "maxim", "reversib", "sirve"};

  /** Verbo con pronombre pegado ("guardarlo", "enviarla"): no nombra un tema. */
  private static final Pattern CLITIC_VERB = Pattern.compile("\\w+(ar|er|ir)(lo|la|los|las|le|les|se|me)");

  static {
    // Prioridad: un fallo explícito primero; "como/pasos" gana a eliminar,
    // borrar o límite, que señalan errores si no se pregunta cómo hacerlo.
    KEYWORDS.put(HelpBlockType.ERRORES, Pattern.compile(
        "\\b(error|falla|fallo|no puedo|no me deja|no funciona|problema|mensaje de)"));
    KEYWORDS.put(HelpBlockType.RESULTADO, Pattern.compile(
        "\\b(que pasa|que veo|resultado|despues de|que ocurre|que sucede)"));
    KEYWORDS.put(HelpBlockType.UBICACION, Pattern.compile(
        "\\b(donde|ruta|menu|ubic|encuentro|acced)"));
    KEYWORDS.put(HelpBlockType.LOGICA, Pattern.compile(
        "\\b(que es|para que sirve|requisito|necesito|quien puede|que rol|condicion|regla|concepto"
            + "|como funciona)"));
    KEYWORDS.put(HelpBlockType.PROCEDIMIENTO, Pattern.compile(
        "\\b(como|pasos|paso a paso|procedimiento)"));
  }

  private HelpQuestionAnalyzer() {
    // Utilitaria sin estado.
  }

  /**
   * Indica si se pide el índice general de áreas.
   *
   * @param message texto de la persona usuaria
   * @return true si pide todas las áreas
   */
  static boolean allAreas(String message) {
    return ALL_AREAS.matcher(normalize(message)).find();
  }

  /**
   * Analiza un mensaje.
   *
   * @param message texto de la persona usuaria
   * @return lo que se entendió
   */
  public static HelpQuestion analyze(String message) {
    String normalized = normalize(message);
    String featureNumber = featureKey(message);
    boolean exploration = EXPLORATION.matcher(normalized).find() || allAreas(message);
    HelpBlockType block = null;
    for (Map.Entry<HelpBlockType, Pattern> entry : KEYWORDS.entrySet()) {
      if (entry.getValue().matcher(normalized).find()) {
        block = entry.getKey();
        break;
      }
    }
    if (block == null && WEAK_ERRORS.matcher(normalized).find()) {
      block = HelpBlockType.ERRORES;
    }
    return new HelpQuestion(exploration, block, featureNumber, topicalWords(normalized));
  }

  // Un decimal es clave solo si abre el mensaje o lo antecede "la",
  // "funcionalidad", etc. ("cargo 1.5 créditos" no lo es).
  private static String featureKey(String message) {
    Matcher key = FEATURE_KEY.matcher(message);
    while (key.find()) {
      String before = normalize(message.substring(0, key.start()));
      if (before.isEmpty() || KEY_PREFIX.matcher(before).find()) {
        return key.group(1);
      }
    }
    return null;
  }

  private static int topicalWords(String normalized) {
    int count = 0;
    for (String token : normalized.split("\\s+")) {
      if (!token.isBlank() && !isNoise(token)) {
        count++;
      }
    }
    return count;
  }

  private static boolean isNoise(String token) {
    if (NOISE.contains(token) || CLITIC_VERB.matcher(token).matches()) {
      return true;
    }
    for (String stem : NOISE_STEMS) {
      if (token.startsWith(stem)) {
        return true;
      }
    }
    return false;
  }

  private static String normalize(String message) {
    String plain = Normalizer.normalize(message, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
    return plain.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9. ]", " ").replaceAll("\\s+", " ").trim();
  }
}
