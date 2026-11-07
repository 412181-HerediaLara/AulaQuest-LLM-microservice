package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import java.text.Normalizer;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Entiende la pregunta con reglas de palabras clave: no usa ningún modelo.
 */
@Component
public class HelpQuestionAnalyzer {

  /** Clave de funcionalidad escrita en el mensaje. */
  private static final Pattern FEATURE_KEY = Pattern.compile("\\b(\\d{1,3}\\.\\d{1,3})\\b");

  /** Frases de quien pide ver qué puede hacer. */
  private static final Pattern EXPLORATION = Pattern.compile(
      "\\b(que puedo hacer|que funciones|que funcionalidades|que temas|que opciones|que ofrece"
          + "|que hay disponible|indice|por donde empiezo)");

  /** Palabras clave por apartado, en orden de prioridad. */
  private static final Map<HelpBlockType, Pattern> KEYWORDS = new LinkedHashMap<>();

  static {
    KEYWORDS.put(HelpBlockType.ERRORES, Pattern.compile(
        "\\b(error|falla|fallo|no puedo|no me deja|no funciona|problema|mensaje de|deshac|revert"
            + "|elimin|borr|limite|maximo|reversible)"));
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

  /** Constructor. */
  public HelpQuestionAnalyzer() {
    init();
  }

  private void init() {
    // No-op constructor for PMD compliance
  }

  /**
   * Analiza un mensaje.
   *
   * @param message texto de la persona usuaria
   * @return lo que se entendió
   */
  public HelpQuestion analyze(String message) {
    String normalized = normalize(message);
    Matcher key = FEATURE_KEY.matcher(message);
    String featureNumber = key.find() ? key.group(1) : null;
    boolean exploration = EXPLORATION.matcher(normalized).find();
    HelpBlockType block = null;
    for (Map.Entry<HelpBlockType, Pattern> entry : KEYWORDS.entrySet()) {
      if (entry.getValue().matcher(normalized).find()) {
        block = entry.getKey();
        break;
      }
    }
    return new HelpQuestion(exploration, block, featureNumber, topicalWords(normalized));
  }

  private int topicalWords(String normalized) {
    int count = 0;
    for (String token : normalized.split("\\s+")) {
      if (!token.isBlank() && !isNoise(token)) {
        count++;
      }
    }
    return count;
  }

  private boolean isNoise(String token) {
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

  private String normalize(String message) {
    String plain = Normalizer.normalize(message, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
    return plain.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9. ]", " ").replaceAll("\\s+", " ").trim();
  }
}
