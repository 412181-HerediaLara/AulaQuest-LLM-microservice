package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption;

/** Llamadas y tokens de un usuario.
 * @param calls cantidad de llamadas
 * @param tokens tokens de entrada y salida */
public record UserVolume(long calls, long tokens) { }
