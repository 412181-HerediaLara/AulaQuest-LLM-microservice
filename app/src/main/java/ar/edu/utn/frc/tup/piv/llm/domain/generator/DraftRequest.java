package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import java.util.UUID;

/**
 * Pedido de generación con su plan calculado por código.
 * @param courseCohortId curso-cohorte del pedido
 * @param scope documentos, páginas y tema de foco elegidos
 * @param plan plan del parcial: un lugar por pregunta
 * @param seed semilla del sorteo de fragmentos
 * @param instructions indicaciones libres del docente, opcionales
 */
public record DraftRequest(
    UUID courseCohortId, MaterialScope scope, ExamPlan plan, long seed, String instructions) { }
