package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.math.BigDecimal;
import java.util.Map;

/** Justificaciones y procedencia segura de una evaluación.
 * @param confidence evaluator confidence
 * @param effectivePrompt prompt used for the evaluation
 * @param justifications safe dimension explanations
 * @param transcriptJson original transcript snapshot
 * @param trace request trace context */
public record EvaluationExplanation(
    BigDecimal confidence,
    String effectivePrompt,
    Map<String, String> justifications,
    String transcriptJson,
    EvaluationTrace trace) { }
