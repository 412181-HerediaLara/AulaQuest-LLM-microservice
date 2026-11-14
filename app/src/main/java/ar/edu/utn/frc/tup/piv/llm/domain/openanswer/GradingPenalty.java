package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import java.math.BigDecimal;

// Una penalización de la pregunta (registro 2026-11-12): una regla que, si la
// respuesta no la cumple, descuenta hasta su peso del total de la pregunta.
// Las reglas las valida GradingPenalties.
/** @param key identificador en la pregunta, distinto de los de criterios
 * @param name nombre visible
 * @param description qué regla controla
 * @param weight cuánto de la pregunta descuenta como máximo, (0, 100] */
public record GradingPenalty(String key, String name, String description, BigDecimal weight) { }
