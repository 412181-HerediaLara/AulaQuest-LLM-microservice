package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.time.Instant;
import java.util.UUID;

/** Uso del tutor de un alumno en el período, sin datos personales.
 * @param studentId identidad opaca del alumno
 * @param calls llamadas al tutor
 * @param tokensIn tokens de entrada
 * @param tokensOut tokens de salida
 * @param lastUsedAt última llamada dentro del período */
public record StudentUsage(UUID studentId, long calls, long tokensIn, long tokensOut, Instant lastUsedAt) { }
