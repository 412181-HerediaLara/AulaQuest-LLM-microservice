package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.time.Instant;
import java.util.UUID;

/** Intentos de un curso que todavía no tienen nota publicada (US #4996).
 * @param courseCohortId cohorte del curso consultado
 * @param pendingCount cantidad de intentos sin nota
 * @param oldestPendingAt cuándo se difirió el más antiguo; {@code null} si no hay */
public record PendingEvaluationCount(UUID courseCohortId, long pendingCount, Instant oldestPendingAt) { }
