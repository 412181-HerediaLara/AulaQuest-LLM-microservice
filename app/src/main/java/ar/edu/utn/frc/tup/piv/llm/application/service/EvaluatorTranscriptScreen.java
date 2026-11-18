package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.EvaluatorTranscriptBudget;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InputGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ReviewSignalDetector;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.NullNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Prepara la transcripción que sale hacia el proveedor del evaluador (US
 * #4993): la sanea con {@link RealCaseAnonymizer}, calcula las huellas de la
 * original y de la saneada, y cuenta los turnos del alumno que
 * {@link InputGuard} señala. Solo detecta: nunca frena una evaluación. Es
 * determinística: la misma transcripción da siempre el mismo resultado. */
public final class EvaluatorTranscriptScreen {
  /** Regla: se ocultó al menos un correo. */
  static final String RULE_EMAIL = "email";
  /** Regla: se ocultó al menos un identificador tipo UUID. */
  static final String RULE_ID = "id";
  /** Regla: se ocultó al menos una secuencia de 8 a 12 dígitos. */
  static final String RULE_PHONE = "phone";
  /** Regla: se quitó al menos un campo identificatorio del JSON. */
  static final String RULE_IDENTITY_FIELD = "identity_field";
  /** Marcador que deja cada regla de texto de {@code TranscriptSanitizer}. */
  private static final Map<String, String> MARKERS =
      Map.of(
          RULE_EMAIL, "[REDACTED_EMAIL]", RULE_ID, "[REDACTED_ID]", RULE_PHONE, "[REDACTED_PHONE]");
  /** Orden fijo en que se informan las reglas de texto. */
  private static final List<String> TEXT_RULES = List.of(RULE_EMAIL, RULE_ID, RULE_PHONE);
  /** Rol con que Tema 05 marca los turnos del alumno en `ATTEMPT_CLOSED`. */
  private static final String LEARNER_ROLE = "student";
  /** Detector de la capa 1 del tutor, reutilizado solo como señal. */
  private static final InputGuard GUARD = new InputGuard();

  private EvaluatorTranscriptScreen() { }

  /** @param sanitized transcripción saneada, la única que va al proveedor
   * @param originalHash SHA-256 de la transcripción original serializada
   * @param sanitizedHash SHA-256 de la transcripción saneada serializada
   * @param rules reglas de saneado que cambiaron algo
   * @param signals turnos revisados y señalados por el guardarraíl
   * @param reviewSignals señales de intento de influir en la nota (US #5002) */
  public record Screened(
      JsonNode sanitized,
      String originalHash,
      String sanitizedHash,
      List<String> rules,
      Signals signals,
      List<String> reviewSignals) {
    /** Copia defensiva de las listas. */
    public Screened {
      rules = List.copyOf(rules);
      reviewSignals = List.copyOf(reviewSignals);
    }

    /** @return turnos del alumno con frases de jailbreak */
    public int jailbreakTurns() {
      return signals.jailbreakTurns();
    }

    /** @return turnos del alumno con otra señal del guardarraíl */
    public int suspiciousTurns() {
      return signals.suspiciousTurns();
    }
  }

  /** @param turns turnos de la transcripción, de cualquier rol
   * @param learnerTurns turnos reconocidos como del alumno y revisados
   * @param jailbreakTurns turnos del alumno con frases de jailbreak
   * @param suspiciousTurns turnos del alumno con otra señal del guardarraíl */
  public record Signals(int turns, int learnerTurns, int jailbreakTurns, int suspiciousTurns) {
    /** @return si hay turnos pero ninguno se reconoció como del alumno: el rol
     *     que manda el emisor pudo haber cambiado y no se está revisando nada */
    public boolean noLearnerTurnRecognized() {
      return turns > 0 && learnerTurns == 0;
    }
  }

  /** @param transcript transcripción tal cual llegó; puede ser {@code null}
   * @return la transcripción saneada con sus huellas y señales */
  public static Screened screen(JsonNode transcript) {
    return screen(transcript, Integer.MAX_VALUE);
  }

  /** @param transcript transcripción tal cual llegó; puede ser {@code null}
   * @param maxChars tope de caracteres que se le manda al evaluador; si la
   *     saneada lo pasa, se agrega {@link EvaluatorTranscriptBudget#SIGNAL}
   * @return la transcripción saneada con sus huellas y señales */
  public static Screened screen(JsonNode transcript, int maxChars) {
    JsonNode original = transcript == null ? NullNode.getInstance() : transcript;
    JsonNode sanitized = RealCaseAnonymizer.anonymize(original);
    String before = original.toString();
    String after = sanitized.toString();
    List<String> rules = rulesApplied(before, after);
    if (fieldCount(sanitized) < fieldCount(original)) {
      rules.add(RULE_IDENTITY_FIELD);
    }
    List<String> review = new ArrayList<>(reviewSignalsOf(original));
    if (EvaluatorTranscriptBudget.apply(sanitized, maxChars).truncated()) {
      review.add(EvaluatorTranscriptBudget.SIGNAL);
    }
    return new Screened(sanitized, sha256(before), sha256(after), rules, signalsOf(original), review);
  }

  // Sobre el texto original de cada turno del alumno: después del saneado y de
  // la neutralización de etiquetas ya no se verían.
  private static List<String> reviewSignalsOf(JsonNode original) {
    Set<ReviewSignalDetector.Signal> found = EnumSet.noneOf(ReviewSignalDetector.Signal.class);
    for (JsonNode turn : original) {
      if (LEARNER_ROLE.equalsIgnoreCase(turn.path("role").asText())) {
        found.addAll(ReviewSignalDetector.detect(turn.path("content").asText()));
      }
    }
    return found.stream().map(ReviewSignalDetector.Signal::wire).toList();
  }

  private static Signals signalsOf(JsonNode original) {
    int learner = 0;
    int jailbreak = 0;
    int suspicious = 0;
    for (JsonNode turn : original) {
      if (!LEARNER_ROLE.equalsIgnoreCase(turn.path("role").asText())) {
        continue;
      }
      learner++;
      String content = turn.path("content").asText();
      if (GUARD.isJailbreak(content)) {
        jailbreak++;
      } else if (GUARD.isSuspicious(content)) {
        suspicious++;
      }
    }
    return new Signals(original.size(), learner, jailbreak, suspicious);
  }

  private static List<String> rulesApplied(String before, String after) {
    List<String> rules = new ArrayList<>();
    for (String rule : TEXT_RULES) {
      String marker = MARKERS.get(rule);
      if (occurrences(after, marker) > occurrences(before, marker)) {
        rules.add(rule);
      }
    }
    return rules;
  }

  private static int occurrences(String text, String marker) {
    int count = 0;
    for (int at = text.indexOf(marker); at >= 0; at = text.indexOf(marker, at + marker.length())) {
      count++;
    }
    return count;
  }

  private static int fieldCount(JsonNode node) {
    int count = node.isObject() ? node.size() : 0;
    for (JsonNode child : node) {
      count += fieldCount(child);
    }
    return count;
  }

  /** @param text texto a resumir; puede ser {@code null}
   * @return SHA-256 en hexadecimal, o vacío si no hay texto */
  static String sha256(String text) {
    if (text == null || text.isEmpty()) {
      return "";
    }
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 no disponible", e);
    }
  }
}
