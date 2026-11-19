package ar.edu.utn.frc.tup.piv.llm.application.model;

/** Evento de aplicación: se registró una corrección docente.
 * Es el punto de enganche de la deriva del evaluador (V3): el servicio de
 * correcciones no conoce a quien lo escucha.
 * @param correction corrección guardada */
public record EvaluationCorrectionRecorded(EvaluationCorrection correction) { }
