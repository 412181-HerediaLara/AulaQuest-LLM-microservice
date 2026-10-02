package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import java.util.UUID;

/**
 * Documento elegido con un rango de páginas opcional.
 *
 * @param documentId documento del curso
 * @param pageFrom primera página, o null para empezar en la primera
 * @param pageTo última página, o null para llegar a la última
 */
public record DocumentRange(UUID documentId, Integer pageFrom, Integer pageTo) { }
