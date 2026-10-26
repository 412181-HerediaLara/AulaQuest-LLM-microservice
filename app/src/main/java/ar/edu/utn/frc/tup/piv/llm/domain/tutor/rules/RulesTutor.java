package ar.edu.utn.frc.tup.piv.llm.domain.tutor.rules;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Tutor sin IA: elige una pregunta guía de un catálogo fijo, sin generar
 * texto. Cascada: concepto reconocido y, si no hay, guion socrático. El
 * nivel sale de las respuestas anteriores de la conversación, así que la
 * misma entrada da siempre la misma pregunta. */
public final class RulesTutor {
  /** Guion socrático general, para cuando no se reconoce ningún concepto. */
  static final List<String> SCRIPT =
      List.of(
          "¿Qué tiene que hacer tu programa? Contámelo en una frase.",
          "¿Qué esperabas que pasara y qué pasó en realidad?",
          "¿En qué parte del código empieza a ser distinto de lo que esperabas?",
          "Seguí tu código a mano con un ejemplo chico: ¿qué valor tiene cada variable?",
          "¿Qué cambio vas a probar primero y cómo vas a saber si funcionó?");

  /** A qué concepto pertenece cada pregunta del catálogo; el guion, a ninguno. */
  private static final Map<String, Optional<RulesConcept>> SOURCE_BY_TEXT = sources();

  /** Reconoce el concepto del turno. */
  private final RulesConceptDetector detector;

  /** Tutor con el catálogo fijo y su detector de conceptos. */
  public RulesTutor() {
    this.detector = new RulesConceptDetector();
  }

  /** Un turno del tutor sin IA.
   * @param message mensaje del alumno
   * @param riskLevel nivel de riesgo del desafío
   * @param reference solución de referencia, o {@code null}
   * @param previousReplies respuestas anteriores del tutor sin IA en esta
   *     conversación, de la más vieja a la más nueva */
  public record Turn(
      String message, String riskLevel, String reference, List<String> previousReplies) { }

  /** @param concept concepto de la pregunta, o vacío si es del guion
   * @param level nivel dentro del concepto o etapa del guion, desde 0
   * @param text pregunta elegida */
  public record Reply(Optional<RulesConcept> concept, int level, String text) { }

  /** @param turn el mensaje y lo que ya respondió el tutor sin IA
   * @return la pregunta guía que corresponde */
  public Reply answer(Turn turn) {
    List<String> previous = turn.previousReplies() == null ? List.of() : turn.previousReplies();
    Optional<RulesConcept> concept =
        detector.detect(turn.message(), turn.riskLevel(), turn.reference());
    if (concept.isPresent()) {
      int level = trailingRepliesOf(concept, previous);
      List<String> questions = concept.get().questions();
      if (level < questions.size()) {
        return new Reply(concept, level, questions.get(level));
      }
    }
    int stage = scriptRepliesIn(previous) % SCRIPT.size();
    return new Reply(Optional.empty(), stage, SCRIPT.get(stage));
  }

  // Preguntas de este concepto desde la última de otro concepto. Las del
  // guion no cortan la cuenta: un concepto agotado sigue con el guion.
  private static int trailingRepliesOf(Optional<RulesConcept> concept, List<String> previous) {
    int count = 0;
    for (int i = previous.size() - 1; i >= 0; i--) {
      Optional<RulesConcept> source = SOURCE_BY_TEXT.get(previous.get(i));
      if (source == null || source.isPresent() && !source.equals(concept)) {
        break;
      }
      if (source.isPresent()) {
        count++;
      }
    }
    return count;
  }

  private static int scriptRepliesIn(List<String> previous) {
    return (int) previous.stream().filter(SCRIPT::contains).count();
  }

  private static Map<String, Optional<RulesConcept>> sources() {
    Map<String, Optional<RulesConcept>> sources = new HashMap<>();
    for (RulesConcept concept : RulesConcept.values()) {
      concept.questions().forEach(q -> sources.put(q, Optional.of(concept)));
    }
    SCRIPT.forEach(step -> sources.put(step, Optional.empty()));
    return Map.copyOf(sources);
  }
}
