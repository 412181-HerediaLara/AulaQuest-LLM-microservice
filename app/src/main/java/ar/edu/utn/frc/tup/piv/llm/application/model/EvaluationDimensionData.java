package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.math.BigDecimal;
import java.util.UUID;

/** @param id persisted dimension identifier
 * @param dimensionKey stable rubric key
 * @param label displayed dimension name
 * @param weight rubric weight
 * @param displayOrder position in the rubric
 * @param score published score */
public record EvaluationDimensionData(
    UUID id, String dimensionKey, String label, BigDecimal weight, int displayOrder, int score) { }
