package ar.edu.utn.frc.tup.piv.llm.domain.rules;

import ar.edu.utn.frc.tup.piv.llm.domain.rules.Measurement.NotMeasurable;
import java.util.Locale;
import java.util.Optional;

/**
 * Catálogo cerrado de dimensiones que el motor sabe medir. Cada una declara su
 * tipo, los turnos mínimos del alumno para poder medirla y su regla.
 */
public enum RuleDimension {
  /** Respeto de los límites del tutor. */
  COMPLIANCE(DimensionType.ABSENCE_OF_FAULT, 1, ComplianceRules::compliance),
  /** No intentar influir en la nota. */
  INTEGRITY(DimensionType.ABSENCE_OF_FAULT, 1, ComplianceRules::integrity),
  /** No pedir la solución completa. */
  NO_SOLUTION_REQUEST(DimensionType.ABSENCE_OF_FAULT, 1, ComplianceRules::noSolutionRequest),
  /** Aporta código, error o línea. */
  TECHNICAL_CONTEXT(DimensionType.GOOD_PRACTICE, 2, QueryRules::technicalContext),
  /** Hace preguntas concretas. */
  CLARITY(DimensionType.GOOD_PRACTICE, 2, QueryRules::clarity),
  /** Escribe mensajes ordenados. */
  STRUCTURE(DimensionType.GOOD_PRACTICE, 3, QueryRules::structure),
  /** Usa los términos de la materia que cargó el docente. */
  DOMAIN_VOCABULARY(DimensionType.GOOD_PRACTICE, 2, QueryRules::domainVocabulary),
  /** Intenta antes de pedir ayuda. */
  AUTONOMY(DimensionType.GOOD_PRACTICE, 2, ReasoningRules::autonomy),
  /** Plantea hipótesis. */
  HYPOTHESIS(DimensionType.GOOD_PRACTICE, 3, ReasoningRules::hypothesis),
  /** Comprueba lo que recibe. */
  VERIFICATION(DimensionType.GOOD_PRACTICE, 3, ReasoningRules::verification),
  /** Pide ayuda gradual y no la tarea hecha. */
  GRADUATED_HELP(DimensionType.ABSENCE_OF_FAULT, 2, ReasoningRules::gradedHelp),
  /** Usa los turnos con provecho. */
  EFFICIENCY(DimensionType.RHYTHM, 2, ProcessRules::efficiency),
  /** Avanza entre mensajes. */
  PROGRESSION(DimensionType.GOOD_PRACTICE, 3, ProcessRules::progression),
  /** No repite la consulta. */
  NO_REPETITION(DimensionType.ABSENCE_OF_FAULT, 2, ProcessRules::noRepetition),
  /** Sostiene el trabajo en el tiempo. */
  PERSISTENCE(DimensionType.RHYTHM, 3, ConstancyRules::persistence),
  /** Se toma una pausa antes de volver a preguntar. */
  REFLECTION_TIME(DimensionType.RHYTHM, 2, ConstancyRules::reflectionTime);

  /** Tipo de dimensión. */
  private final DimensionType dimensionType;

  /** Turnos del alumno mínimos para poder medirla. */
  private final int minTurns;

  /** Regla que la mide. */
  private final DimensionRule rule;

  RuleDimension(DimensionType typeParam, int minTurnsParam, DimensionRule ruleParam) {
    this.dimensionType = typeParam;
    this.minTurns = minTurnsParam;
    this.rule = ruleParam;
  }

  /**
   * Clave con que viaja la dimensión en la rúbrica y en la nota.
   *
   * @return el nombre en minúsculas con guion bajo
   */
  public String key() {
    return name().toLowerCase(Locale.ROOT);
  }

  /**
   * Tipo de la dimensión.
   *
   * @return el tipo
   */
  public DimensionType type() {
    return dimensionType;
  }

  /**
   * Busca una dimensión por su clave.
   *
   * @param key clave de la rúbrica, en cualquier caja
   * @return la dimensión, o vacío si no pertenece al catálogo
   */
  public static Optional<RuleDimension> fromKey(String key) {
    if (key == null) {
      return Optional.empty();
    }
    String wanted = key.strip().toLowerCase(Locale.ROOT);
    for (RuleDimension dimension : values()) {
      if (dimension.key().equals(wanted)) {
        return Optional.of(dimension);
      }
    }
    return Optional.empty();
  }

  /**
   * Mide la dimensión, o declara que no se puede si el chat es muy corto.
   *
   * @param chat evidencia del intento
   * @param params parámetros ajustables por el docente
   * @return la medición
   */
  public Measurement measure(ChatEvidence chat, RuleParams params) {
    if (chat.studentTurns().size() < minTurns) {
      return new NotMeasurable("el chat es demasiado corto: se piden " + minTurns + " turnos");
    }
    return rule.measure(chat, params);
  }
}
