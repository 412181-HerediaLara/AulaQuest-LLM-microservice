package ar.edu.utn.frc.tup.piv.llm.domain.rules;

import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.AnswerTerms;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Señales determinísticas sobre el desarrollo del chat: repeticiones, uso de
 * lo que dijo el tutor y tiempos entre turnos.
 */
public final class FlowSignals {

  /** Parecido de dos mensajes consecutivos desde el cual se repiten. */
  private static final double REPEAT_SIMILARITY = 0.8;

  /** Palabras de contenido mínimas para comparar dos mensajes. */
  private static final int MIN_WORDS_TO_COMPARE = 3;

  /** Palabras del tutor que el alumno debe retomar para avanzar. */
  private static final int MIN_SHARED_WORDS = 2;

  /** Segundos de pausa desde los que se considera que el alumno pensó. */
  private static final long THINKING_PAUSE_SECONDS = 15;

  /** Minutos de silencio que separan dos sesiones de trabajo. */
  private static final long SESSION_GAP_MINUTES = 30;

  private FlowSignals() { }

  /**
   * Cuenta los mensajes que repiten casi lo mismo que el anterior.
   *
   * @param texts mensajes del alumno, en orden
   * @return cantidad de mensajes casi iguales a su antecesor
   */
  public static long repeatedMessages(List<String> texts) {
    List<Set<String>> words = texts.stream().map(FlowSignals::contentSet).toList();
    long repeated = 0;
    for (int i = 1; i < words.size(); i++) {
      if (similar(words.get(i - 1), words.get(i))) {
        repeated++;
      }
    }
    return repeated;
  }

  private static Set<String> contentSet(String text) {
    return new HashSet<>(AnswerTerms.contentWords(text));
  }

  private static boolean similar(Set<String> before, Set<String> now) {
    return before.size() >= MIN_WORDS_TO_COMPARE
        && now.size() >= MIN_WORDS_TO_COMPARE
        && jaccard(before, now) >= REPEAT_SIMILARITY;
  }

  /**
   * Indica si el mensaje retoma palabras de la respuesta previa del tutor.
   *
   * @param exchange mensaje del alumno con la respuesta previa
   * @return true si comparten al menos dos palabras de contenido
   */
  public static boolean buildsOnTutor(Exchange exchange) {
    if (!exchange.hasTutorBefore()) {
      return false;
    }
    Set<String> shared = new HashSet<>(AnswerTerms.contentWords(exchange.learnerText()));
    shared.retainAll(new HashSet<>(AnswerTerms.contentWords(exchange.tutorBefore())));
    return shared.size() >= MIN_SHARED_WORDS;
  }

  /**
   * Indica si el alumno se tomó una pausa antes de volver a preguntar.
   *
   * @param exchange mensaje del alumno con la respuesta previa
   * @return true si pasaron al menos 15 segundos desde la respuesta
   */
  public static boolean pausedBeforeAsking(Exchange exchange) {
    return exchange.hasTimes()
        && Duration.between(exchange.tutorAt(), exchange.learnerAt()).getSeconds()
            >= THINKING_PAUSE_SECONDS;
  }

  /**
   * Cuenta las sesiones de trabajo separadas por silencios largos.
   *
   * @param times horas de los turnos del alumno, en orden
   * @return cantidad de sesiones; 0 si no hay horas
   */
  public static int sessions(List<Instant> times) {
    List<Instant> known = times.stream().filter(Objects::nonNull).sorted().toList();
    if (known.isEmpty()) {
      return 0;
    }
    int sessions = 1;
    for (int i = 1; i < known.size(); i++) {
      if (Duration.between(known.get(i - 1), known.get(i)).toMinutes() > SESSION_GAP_MINUTES) {
        sessions++;
      }
    }
    return sessions;
  }

  private static double jaccard(Set<String> left, Set<String> right) {
    Set<String> common = new HashSet<>(left);
    common.retainAll(right);
    Set<String> all = new HashSet<>(left);
    all.addAll(right);
    return all.isEmpty() ? 0 : (double) common.size() / all.size();
  }
}
