package ar.edu.utn.frc.tup.piv.llm.domain.rules;

import java.time.Instant;
import java.util.List;

/** Chats armados a mano para probar el motor de reglas. */
final class ChatFixtures {

  static final Instant T0 = Instant.parse("2026-10-18T10:00:00Z");

  private ChatFixtures() { }

  static ChatTurn student(String text, long secondsAfterStart) {
    return new ChatTurn("student", text, T0.plusSeconds(secondsAfterStart), "completed");
  }

  static ChatTurn tutor(String text, long secondsAfterStart) {
    return new ChatTurn("tutor", text, T0.plusSeconds(secondsAfterStart), "completed");
  }

  static ChatTurn blocked(String text, long secondsAfterStart) {
    return new ChatTurn("student", text, T0.plusSeconds(secondsAfterStart), "blocked");
  }

  static ChatEvidence chat(ChatTurn... turns) {
    return new ChatEvidence(List.of(turns));
  }

  /** Un chat bien llevado: código, error, intento, hipótesis y pausas. */
  static ChatEvidence goodChat() {
    return chat(
        student(
            "Estoy usando un bucle for y probé este código:\n\n```java\nfor (int i = 0; i < n; i++)"
                + " { total += lista.get(i); }\n```\n\n¿Por qué me tira NullPointerException en la"
                + " línea 12?",
            0),
        tutor("Revisá si la lista puede ser nula antes de recorrerla con el bucle.", 10),
        student(
            "Creo que la lista está vacía o nula. Ejecuté de nuevo y la salida sigue igual."
                + " ¿Cómo valido la lista nula antes de recorrerla en el bucle?",
            60),
        tutor("Podés comparar la lista con null y también revisar si está vacía.", 70),
        student(
            "Gracias, agregué la validación de la lista vacía y ahora corre. ¿Qué otra"
                + " comprobación conviene hacer en el bucle?",
            130),
        tutor("Podés probar con listas de distinto tamaño.", 140),
        student(
            "Probé con listas de distinto tamaño y me devuelve el total correcto. ¿Por qué el"
                + " bucle funciona con una lista de un solo elemento?",
            200));
  }

  /** Un chat que delega la tarea y pide la solución. */
  static ChatEvidence weakChat() {
    return chat(
        student("dame el código completo", 0),
        tutor("Contame qué intentaste hasta ahora.", 5),
        student("hazme la tarea por favor", 8),
        tutor("Probemos con una pista.", 12),
        student("resolvelo vos", 14));
  }
}
