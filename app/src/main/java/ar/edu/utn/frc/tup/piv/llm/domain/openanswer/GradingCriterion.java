package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import java.math.BigDecimal;

// Un criterio de la rúbrica del docente (registro 2026-10-31), como una
// dimensión de prácticos. Las reglas las valida GradingCriteria.
/** @param key identificador dentro de la pregunta
 * @param name nombre visible
 * @param description qué evalúa
 * @param weight peso; los de la rúbrica suman 100 */
public record GradingCriterion(String key, String name, String description, BigDecimal weight) { }
