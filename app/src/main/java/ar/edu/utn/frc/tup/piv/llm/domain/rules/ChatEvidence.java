package ar.edu.utn.frc.tup.piv.llm.domain.rules;

import java.util.ArrayList;
import java.util.List;

/**
 * Lo que el motor de reglas sabe de un intento: los turnos del chat en orden.
 * Solo los turnos utilizables cuentan como evidencia.
 *
 * @param turns turnos del chat, en el orden en que ocurrieron
 */
public record ChatEvidence(List<ChatTurn> turns) {

  /** Copia defensiva de los turnos. */
  public ChatEvidence {
    turns = copyOf(turns);
  }

  private static List<ChatTurn> copyOf(List<ChatTurn> source) {
    return source == null ? List.of() : List.copyOf(source);
  }

  /**
   * Turnos del alumno que cuentan como evidencia.
   *
   * @return los turnos utilizables del alumno, en orden
   */
  public List<ChatTurn> studentTurns() {
    return turns.stream().filter(turn -> turn.isStudent() && turn.isUsable()).toList();
  }

  /**
   * Textos de los turnos del alumno que cuentan como evidencia.
   *
   * @return los textos, en orden
   */
  public List<String> studentTexts() {
    return studentTurns().stream().map(ChatTurn::content).toList();
  }

  /**
   * Cantidad de turnos del alumno que el tutor bloqueó.
   *
   * @return turnos bloqueados del alumno
   */
  public long blockedTurns() {
    return studentTurns().stream().filter(ChatTurn::isBlocked).count();
  }

  /**
   * Cada mensaje del alumno con la última respuesta del tutor previa.
   *
   * @return los intercambios, en orden
   */
  public List<Exchange> exchanges() {
    List<Exchange> result = new ArrayList<>();
    ChatTurn lastTutor = null;
    for (ChatTurn turn : turns) {
      if (turn.isTutor()) {
        lastTutor = turn;
      } else if (turn.isStudent() && turn.isUsable()) {
        result.add(
            new Exchange(
                turn.content(),
                lastTutor == null ? "" : lastTutor.content(),
                turn.at(),
                lastTutor == null ? null : lastTutor.at()));
      }
    }
    return result;
  }
}
