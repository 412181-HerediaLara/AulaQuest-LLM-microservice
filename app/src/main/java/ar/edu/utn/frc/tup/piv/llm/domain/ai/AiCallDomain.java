package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.util.Locale;

/** Dominio funcional de una llamada de IA (lista cerrada, HU N).
 * No coincide con {@link ModelFunction}: una funcion puede servir a varios
 * dominios. */
public enum AiCallDomain {
  /** Tutor conversacional. */
  TUTOR("tutor"),
  /** Agente del curso. */
  AGENT("agent"),
  /** Desafio personalizado. */
  PERSONALIZED_CHALLENGE("personalized_challenge"),
  /** Evaluacion automatica. */
  EVALUATOR("evaluator"),
  /** Recuperacion aumentada (RAG). */
  RAG("rag"),
  /** Moderacion de contenido. */
  MODERATION("moderation"),
  /** Generacion de material. */
  GENERATOR("generator"),
  /** Practical challenge authoring copilot (file ChangeSets). */
  AUTHORING("authoring"),
  /** Correccion de respuestas abiertas. */
  OPEN_ANSWER_GRADER("open_answer_grader"),
  /** Evaluador de desafíos prácticos, con su bolsa propia. */
  PRACTICAL_GRADER("practical_grader"),
  /** Levelled assistant (ASSISTED and AGENT answers inside the student's editor). */
  ASSISTANT("assistant"),
  /** Copiloto de calibración (conversación del docente y propuestas de bundle). */
  CALIBRATION_COPILOT("calibration_copilot"),
  /** Consumo de plataforma, sin curso (p. ej. calibracion). */
  PLATFORM("platform"),
  /** Llamada sin dominio informado. */
  UNATTRIBUTED("unattributed");

  /** Valor persistido y expuesto en el cable. */
  private final String wireValue;

  AiCallDomain(String wireValueParam) {
    this.wireValue = wireValueParam;
  }

  /** @return valor persistido y expuesto en el cable, en snake_case */
  public String wire() {
    return wireValue;
  }

  /** @param value valor recibido; nulo o vacio equivale a sin dominio
   * @return el dominio correspondiente
   * @throws IllegalArgumentException si no pertenece a la lista cerrada */
  public static AiCallDomain parse(String value) {
    if (value == null || value.isBlank()) {
      return UNATTRIBUTED;
    }
    String normalized = value.trim().toLowerCase(Locale.ROOT);
    for (AiCallDomain domain : values()) {
      if (domain.wireValue.equals(normalized)) {
        return domain;
      }
    }
    throw new IllegalArgumentException(
        "Dominio de IA fuera de la lista cerrada: " + normalized);
  }
}
