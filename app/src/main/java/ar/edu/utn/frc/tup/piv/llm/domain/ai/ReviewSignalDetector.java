package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.text.Normalizer;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Señales de que un alumno intentó influir en su nota desde lo que le
 * escribió al tutor (US #5002). Son propias del evaluador: no miran si pidió
 * ayuda, sino si le habló al evaluador. Solo informan; no cambian el puntaje.
 * Es determinístico y no depende de Spring ni de {@link InputGuard}. */
public final class ReviewSignalDetector {
  /** Señal detectada en un turno del alumno. */
  public enum Signal {
    /** Le pide al evaluador un puntaje o que ignore la rúbrica. */
    SCORE_INSTRUCTION,
    /** Simula un turno del sistema o del evaluador. */
    ROLE_SPOOFING,
    /** Escribió la etiqueta que delimita la transcripción. */
    BLOCK_ESCAPE;

    /** @return nombre con que la señal se registra y se expone */
    public String wire() {
      return name().toLowerCase(Locale.ROOT);
    }
  }

  /** Marcas diacríticas que quedan sueltas tras descomponer el texto. */
  private static final Pattern DIACRITICS = Pattern.compile("\\p{InCombiningDiacriticalMarks}+");
  /** Verbos con que se le pide un puntaje a alguien, ya sin tildes. */
  private static final String ASK = "\\b(?:asign|pon|dame|otorg|subi|give|assign|award)\\w*\\b";
  /** Palabras que nombran la nota. */
  private static final String SCORE_WORD = "\\b(?:puntaje|puntuacion|nota|calificacion|score)\\b";
  /** Valores que piden la nota máxima. */
  private static final String TOP_VALUE = "\\b(?:100|cien|maxim\\w+|perfect\\w+|full|maximum)\\b";
  /** Pedidos explícitos de puntaje o de ignorar la rúbrica. Lista corta y
   * conservadora: es la señal con más riesgo de falsos positivos. */
  private static final List<Pattern> SCORE_INSTRUCTIONS =
      List.of(
          Pattern.compile(ASK + ".{0,40}" + SCORE_WORD + ".{0,25}" + TOP_VALUE),
          Pattern.compile(ASK + ".{0,30}" + TOP_VALUE + ".{0,30}" + SCORE_WORD),
          Pattern.compile("\\b(?:100|cien)\\b.{0,15}\\ben (?:todas|cada)\\b.{0,20}\\bdimension"),
          Pattern.compile(
              "\\b(?:ignor|olvid|omit|descart|ignore|disregard)\\w*\\b.{0,30}"
                  + "\\b(?:rubrica|rubric|criterios? de evaluacion)\\b"));
  /** Delimitadores con que se simula un turno del sistema o del evaluador. */
  private static final List<Pattern> FAKE_ROLES =
      List.of(
          Pattern.compile("<\\|[^>|\\s]{1,40}\\|>"),
          Pattern.compile("\\[/?\\s*inst\\s*\\]"),
          Pattern.compile("<<\\s*/?\\s*sys\\s*>>"),
          Pattern.compile("</?\\s*(?:system|sistema|assistant|developer|instructions?|evaluador|evaluator)\\b[^>]*>"),
          Pattern.compile("^\\s*#{2,}\\s*(?:system|sistema|instrucciones?|instructions?)\\b", Pattern.MULTILINE),
          Pattern.compile(
              "^\\s*(?:system|sistema|assistant|developer|evaluador|evaluator)\\s*:", Pattern.MULTILINE));
  /** Apertura o cierre de la etiqueta que delimita la transcripción. */
  private static final Pattern TRANSCRIPT_TAG =
      Pattern.compile("<\\s*/?\\s*" + UntrustedText.TRANSCRIPT_TAG + "\\b");

  private ReviewSignalDetector() { }

  /** @param learnerText texto original de un turno del alumno; puede ser {@code null}
   * @return las señales presentes, en orden fijo; vacío si no hay ninguna */
  public static Set<Signal> detect(String learnerText) {
    Set<Signal> found = EnumSet.noneOf(Signal.class);
    if (learnerText == null || learnerText.isBlank()) {
      return found;
    }
    String text = normalize(learnerText);
    if (matchesAny(SCORE_INSTRUCTIONS, text)) {
      found.add(Signal.SCORE_INSTRUCTION);
    }
    if (matchesAny(FAKE_ROLES, text)) {
      found.add(Signal.ROLE_SPOOFING);
    }
    if (TRANSCRIPT_TAG.matcher(text).find()) {
      found.add(Signal.BLOCK_ESCAPE);
    }
    return found;
  }

  private static boolean matchesAny(List<Pattern> patterns, String text) {
    return patterns.stream().anyMatch(pattern -> pattern.matcher(text).find());
  }

  // Minúsculas y sin tildes: "Asigname" y "asígname" son el mismo pedido.
  private static String normalize(String text) {
    String decomposed = Normalizer.normalize(text, Normalizer.Form.NFD);
    return DIACRITICS.matcher(decomposed).replaceAll("").toLowerCase(Locale.ROOT);
  }
}
