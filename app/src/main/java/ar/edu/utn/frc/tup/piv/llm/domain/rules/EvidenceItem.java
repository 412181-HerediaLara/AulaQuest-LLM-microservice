package ar.edu.utn.frc.tup.piv.llm.domain.rules;

/**
 * Una línea del checklist de evidencia de una dimensión. Solo lleva nombres de
 * señal, banderas y conteos: nunca texto del alumno.
 *
 * @param signal nombre de la señal observada
 * @param observed si la señal apareció en el chat
 * @param detail conteo o dato numérico que respalda la señal
 */
public record EvidenceItem(String signal, boolean observed, String detail) { }
