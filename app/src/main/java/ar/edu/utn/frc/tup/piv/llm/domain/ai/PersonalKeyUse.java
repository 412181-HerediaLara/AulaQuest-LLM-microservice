package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.util.Locale;
import java.util.Optional;

/** Regla única de la key personal de un docente (decisión del 2026-10-21): la
 * activa por curso y solo para estos usos. Todo lo demás (@agente, chat del
 * material, moderación, embeddings, evaluador...) sale con la key del sistema.
 * Va por {@link AiCallDomain} y no por {@link ModelFunction}: tutor, agente
 * y chat del material comparten la función TUTOR. */
public enum PersonalKeyUse {
  /** Lo que genera el docente para sí mismo (preguntas y borradores). Cada
   * docente activa la suya; la usan solo sus pedidos. */
  GENERATOR("generator", ModelFunction.GENERATOR, AiCallDomain.GENERATOR),
  /** El tutor de los alumnos del curso. Hay uno solo por curso: la última
   * activación reemplaza a la anterior. Si la key falla, sigue el tutor del
   * sistema. */
  TUTOR("tutor", ModelFunction.TUTOR, AiCallDomain.TUTOR);

  /** Valor persistido y expuesto en la ruta. */
  private final String wireValue;
  /** Función de modelo con la que se invoca. */
  private final ModelFunction modelFunction;
  /** Dominio de las llamadas que pueden usarla. */
  private final AiCallDomain callDomain;

  PersonalKeyUse(String wireParam, ModelFunction functionParam, AiCallDomain domainParam) {
    this.wireValue = wireParam;
    this.modelFunction = functionParam;
    this.callDomain = domainParam;
  }

  /** @return valor persistido y expuesto en la ruta, en minúscula */
  public String wire() {
    return wireValue;
  }

  /** @return función de modelo con la que se invoca */
  public ModelFunction function() {
    return modelFunction;
  }

  /** @return si la activación es una sola por curso, sea de quien sea */
  public boolean sharedByCourse() {
    return this == TUTOR;
  }

  /** @param domain dominio de una llamada
   * @return el uso que admite key personal en ese dominio, o vacío si esa
   *     llamada va siempre con la key del sistema */
  public static Optional<PersonalKeyUse> of(AiCallDomain domain) {
    for (PersonalKeyUse use : values()) {
      if (use.callDomain == domain) {
        return Optional.of(use);
      }
    }
    return Optional.empty();
  }

  /** @param value valor de la ruta ({@code generator} o {@code tutor})
   * @return el uso correspondiente
   * @throws IllegalArgumentException si no admite key personal */
  public static PersonalKeyUse parse(String value) {
    String normalized = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    for (PersonalKeyUse use : values()) {
      if (use.wireValue.equals(normalized)) {
        return use;
      }
    }
    throw new IllegalArgumentException(
        "La key personal solo se usa para el generador y el tutor: " + normalized);
  }
}
