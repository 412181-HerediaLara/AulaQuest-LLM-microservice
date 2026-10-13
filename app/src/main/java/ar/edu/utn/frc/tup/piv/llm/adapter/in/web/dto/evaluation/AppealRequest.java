package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.evaluation;

// Pedido del alumno para apelar su nota; el motivo es obligatorio.
public record AppealRequest(String reason) { }
