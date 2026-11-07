package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import java.text.Normalizer;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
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
    int words = normalized.isBlank() ? 0 : normalized.split("\\s+").length;
    return new HelpQuestion(exploration, block, featureNumber, words);
  }

  private String normalize(String message) {
    String plain = Normalizer.normalize(message, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
    return plain.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9. ]", " ").replaceAll("\\s+", " ").trim();
  }
}
