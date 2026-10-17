package ar.edu.utn.frc.tup.piv.llm.domain.tutor.rules;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reconoce el concepto de un turno con reglas fijas, sin IA: primero por
 * las palabras del mensaje y, si no hay ninguna, por la estructura de la
 * solución de referencia. La referencia solo sirve para elegir el tema:
 * nunca se copia ni se muestra. */
public final class RulesConceptDetector {
  /** Nivel de riesgo en el que la referencia no se usa. */
  private static final String HIGH_RISK = "high";
  /** Declaración de un método: captura su nombre. */
  private static final Pattern METHOD_DECLARATION =
      Pattern.compile("\\b([A-Za-z_]\\w*)\\s*\\([^()]*\\)\\s*(?:throws[\\w\\s,.]+)?\\{");
  /** Uso de colecciones de Java. */
  private static final Pattern COLLECTION_USE =
      Pattern.compile("\\b(?:List|ArrayList|Map|HashMap|Set|HashSet)\\b");
  /** Uso de arreglos. */
  private static final Pattern ARRAY_USE = Pattern.compile("\\[\\s*]|\\.length\\b");
  /** Uso de cadenas. */
  private static final Pattern STRING_USE = Pattern.compile("\\bString\\b");
  /** Bucles. */
  private static final Pattern LOOP_USE = Pattern.compile("\\b(?:for|while)\\s*\\(");
  /** Condiciones. */
  private static final Pattern CONDITION_USE = Pattern.compile("\\bif\\s*\\(");
  /** Palabras reservadas que parecen llamadas pero no lo son. */
  private static final Pattern KEYWORD =
      Pattern.compile("if|for|while|switch|catch|return|new|synchronized");
  /** Marcas diacríticas, para quitar las tildes. */
  private static final Pattern DIACRITICS = Pattern.compile("\\p{M}+");
  /** Llave que abre un bloque. */
  private static final char OPEN_BRACE = '{';
  /** Llave que cierra un bloque. */
  private static final char CLOSE_BRACE = '}';

  /** Declaraciones de método que se revisan para detectar recursión. */
  private final Pattern methodDeclaration;

  /** Detector con las reglas fijas de la clase. */
  public RulesConceptDetector() {
    this.methodDeclaration = METHOD_DECLARATION;
  }

  /** @param message mensaje del alumno
   * @param riskLevel nivel de riesgo del desafío
   * @param reference solución de referencia, o {@code null}
   * @return el concepto, o vacío si no se reconoce ninguno */
  public Optional<RulesConcept> detect(String message, String riskLevel, String reference) {
    Optional<RulesConcept> fromMessage = fromMessage(message);
    if (fromMessage.isPresent() || HIGH_RISK.equals(riskLevel)) {
      return fromMessage;
    }
    return fromReference(reference);
  }

  /** @param message mensaje del alumno
   * @return el primer concepto del catálogo que nombra el mensaje */
  Optional<RulesConcept> fromMessage(String message) {
    if (message == null || message.isBlank()) {
      return Optional.empty();
    }
    String normalized = normalize(message);
    for (RulesConcept concept : RulesConcept.values()) {
      if (concept.mentionedIn(normalized)) {
        return Optional.of(concept);
      }
    }
    return Optional.empty();
  }

  /** @param reference solución de referencia, o {@code null}
   * @return el concepto principal que usa la referencia */
  Optional<RulesConcept> fromReference(String reference) {
    if (reference == null || reference.isBlank()) {
      return Optional.empty();
    }
    RulesConcept concept = null;
    if (callsItself(reference)) {
      concept = RulesConcept.RECURSION;
    } else if (COLLECTION_USE.matcher(reference).find()) {
      concept = RulesConcept.COLLECTIONS;
    } else if (ARRAY_USE.matcher(reference).find()) {
      concept = RulesConcept.ARRAYS;
    } else if (STRING_USE.matcher(reference).find()) {
      concept = RulesConcept.STRINGS;
    } else if (LOOP_USE.matcher(reference).find()) {
      concept = RulesConcept.LOOPS;
    } else if (CONDITION_USE.matcher(reference).find()) {
      concept = RulesConcept.CONDITIONS;
    }
    return Optional.ofNullable(concept);
  }

  // Un método se llama a sí mismo si su nombre aparece como llamada
  // dentro de su propio cuerpo, entre sus llaves.
  private boolean callsItself(String code) {
    Matcher declaration = methodDeclaration.matcher(code);
    while (declaration.find()) {
      String name = declaration.group(1);
      if (KEYWORD.matcher(name).matches()) {
        continue;
      }
      String body = code.substring(declaration.end(), bodyEnd(code, declaration.end()));
      Pattern call = Pattern.compile("\\b" + Pattern.quote(name) + "\\s*\\(");
      if (call.matcher(body).find()) {
        return true;
      }
    }
    return false;
  }

  // Posición de la llave que cierra el cuerpo que empieza en start.
  private static int bodyEnd(String code, int start) {
    int depth = 1;
    for (int i = start; i < code.length(); i++) {
      char c = code.charAt(i);
      if (c == OPEN_BRACE) {
        depth++;
      } else if (c == CLOSE_BRACE) {
        depth--;
        if (depth == 0) {
          return i;
        }
      }
    }
    return code.length();
  }

  /** @param text texto libre
   * @return el texto sin tildes y en minúsculas */
  static String normalize(String text) {
    String decomposed = Normalizer.normalize(text, Normalizer.Form.NFD);
    return DIACRITICS.matcher(decomposed).replaceAll("").toLowerCase(Locale.ROOT);
  }
}
