package ar.edu.utn.frc.tup.piv.llm.application.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;

/** Decide qué parte de la transcripción de un intento se puede evaluar, según
 * el acuerdo con Tema 05 (US #4463). Un chat vacío no tiene evidencia y un
 * turno con {@code outcome} {@code unavailable} es una falla del servicio de
 * ayuda, no una conducta del alumno: no se le manda al modelo ni se le cobra.
 * Los turnos sin {@code outcome} (eventos v1) cuentan como utilizables. */
public final class EvaluableTranscript {
  /** Valor de {@code outcome} de una pregunta que quedó sin ayuda utilizable. */
  static final String OUTCOME_UNAVAILABLE = "unavailable";

  private EvaluableTranscript() { }

  /** Qué se puede hacer con la transcripción. El nombre es el motivo que se
   * publica en `SCORE_NOT_EVALUATED`. */
  public enum Verdict {
    /** Hay evidencia para evaluar. */
    EVALUABLE,
    /** La transcripción no tiene ningún turno. */
    NO_CHAT,
    /** Todos los turnos son preguntas sin ayuda utilizable. */
    NO_USABLE_TUTOR_RESPONSE
  }

  /** @param verdict qué se puede hacer con la transcripción
   * @param usable turnos que van al modelo, sin los {@code unavailable} */
  public record Selection(Verdict verdict, JsonNode usable) {
    /** @return si hay evidencia para pedirle una nota al modelo */
    public boolean evaluable() {
      return verdict == Verdict.EVALUABLE;
    }

    /** @return motivo publicado en `SCORE_NOT_EVALUATED` */
    public String reason() {
      return verdict.name();
    }
  }

  /** @param transcript transcripción tal cual llegó; puede ser {@code null}
   * @return el veredicto y los turnos utilizables */
  public static Selection select(JsonNode transcript) {
    if (transcript == null || transcript.isNull() || transcript.isEmpty()) {
      return new Selection(Verdict.NO_CHAT, transcript);
    }
    if (!transcript.isArray()) {
      // Un valor no vacío que no es un arreglo. Inalcanzable desde el listener,
      // que
      // lo rechaza; un escalar vacío ya salió arriba como NO_CHAT. Se deja
      // evaluable: NO_CHAT publicaría un resultado sin nota falso.
      return new Selection(Verdict.EVALUABLE, transcript);
    }
    ArrayNode usable = JsonNodeFactory.instance.arrayNode();
    for (JsonNode turn : transcript) {
      if (!OUTCOME_UNAVAILABLE.equalsIgnoreCase(turn.path("outcome").asText())) {
        usable.add(turn);
      }
    }
    if (usable.isEmpty()) {
      return new Selection(Verdict.NO_USABLE_TUTOR_RESPONSE, usable);
    }
    return new Selection(
        Verdict.EVALUABLE, usable.size() == transcript.size() ? transcript : usable);
  }
}
