package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.util.Locale;
import java.util.Optional;

/** Regla única de la key personal de un docente (2026-10-21, ampliada el
 * 2026-10-24): la activa por curso y solo para estos usos. Lo demás sale con
 * la key del sistema. Va por {@link AiCallDomain} y {@link ModelFunction}
 * juntos: el clasificador comparte el dominio TUTOR con el tutor, y tutor,
 * agente y chat del material comparten la función TUTOR. */
public enum PersonalKeyUse {
  /** Lo que genera el docente para sí mismo (preguntas y borradores). Cada
   * docente activa la suya; la usan solo sus pedidos. */
  GENERATOR("generator", ModelFunction.GENERATOR, AiCallDomain.GENERATOR),
  /** El tutor de los alumnos del curso. Hay uno solo por curso: la última
   * activación reemplaza a la anterior. Si la key falla, sigue el tutor del
   * sistema. */
  TUTOR("tutor", ModelFunction.TUTOR, AiCallDomain.TUTOR),
  /** El agente de código, compartido por curso. */
  CODE_AGENT("code_agent", ModelFunction.CODE_AGENT, AiCallDomain.ASSISTANT),
  /** El clasificador de intención del tutor: corre en el dominio del tutor
   * pero con su propia función. Uno por curso; si la key falla, sigue la
   * cadena del sistema. */
  MODERATOR("moderator", ModelFunction.MODERATOR, AiCallDomain.TUTOR),
  /** El generador de prácticos (copiloto de autoría). Uno por curso. */
  AUTHORING("authoring", ModelFunction.AUTHORING, AiCallDomain.AUTHORING),
  /** El corrector de desafíos prácticos. Uno por curso. */
  PRACTICAL_GRADER("practical_grader", ModelFunction.PRACTICAL_GRADER, AiCallDomain.PRACTICAL_GRADER),
  /** El corrector de preguntas abiertas. Uno por curso. */
  OPEN_ANSWER_GRADER("open_answer_grader", ModelFunction.OPEN_ANSWER_GRADER, AiCallDomain.OPEN_ANSWER_GRADER),
  /** El @agente del curso, con su propia key (aparte de la del tutor). Uno
   * por curso; solo su generación, no la recuperación ni los embeddings. */
  AGENT("agent", ModelFunction.AGENT, AiCallDomain.AGENT),
  /** Los evaluadores (corrección de intentos y de abiertas), solo con el
   * mismo modelo que ya calibró la administración para el curso. Uno por
   * curso. */
  EVALUATOR("evaluator", ModelFunction.EVALUATOR, AiCallDomain.EVALUATOR),
  /** Los embeddings del RAG del curso (ingesta, reindexado y consulta). Uno
   * por curso y se resuelve por función, no por dominio: lo llaman el RAG, el
   * tutor y el agente. El índice queda atado al modelo de esta key. */
  EMBEDDING("embedding", ModelFunction.EMBEDDING, AiCallDomain.RAG);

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
    return this != GENERATOR;
  }

  /** @return si lo que genera lo ven los alumnos, así que cuenta para su tope
   *     por alumno; el generador de teóricos y el de prácticos son del docente */
  public boolean visibleToStudents() {
    return this != GENERATOR && this != AUTHORING && this != EMBEDDING;
  }

  /** @return dominio de las llamadas que pueden usarla */
  public AiCallDomain domain() {
    return callDomain;
  }

  /** @param domain dominio de una llamada
   * @param function función con la que se invoca; el clasificador del tutor
   *     ({@link ModelFunction#MODERATOR}) comparte el dominio del tutor
   * @return el uso que admite key personal en ese dominio y función, o vacío
   *     si esa llamada va siempre con la key del sistema */
  public static Optional<PersonalKeyUse> of(AiCallDomain domain, ModelFunction function) {
    if (domain == null || function == null) {
      return Optional.empty();
    }
    // Los embeddings se resuelven por función y curso: se llaman desde varios
    // dominios, pero nunca desde la plataforma (calibración, benchmark).
    if (function == ModelFunction.EMBEDDING) {
      return embeddingOf(domain);
    }
    // El @agente puede heredar la función TUTOR (D7).
    if (domain == AiCallDomain.AGENT
        && (function == ModelFunction.AGENT || function == ModelFunction.TUTOR)) {
      return Optional.of(AGENT);
    }
    // El corrector de abiertas sin modelo propio usa el del evaluador.
    if (domain == AiCallDomain.OPEN_ANSWER_GRADER && function == ModelFunction.EVALUATOR) {
      return Optional.of(EVALUATOR);
    }
    // Dominio y función juntos.
    for (PersonalKeyUse use : values()) {
      if (use.callDomain == domain && use.modelFunction == function) {
        return Optional.of(use);
      }
    }
    return Optional.empty();
  }

  private static Optional<PersonalKeyUse> embeddingOf(AiCallDomain domain) {
    return domain == AiCallDomain.PLATFORM || domain == AiCallDomain.UNATTRIBUTED
        ? Optional.empty() : Optional.of(EMBEDDING);
  }

  /** @param value valor de la ruta ({@code generator}, {@code tutor}, ...)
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
        "La key personal no se usa para esta función: " + normalized);
  }
}
