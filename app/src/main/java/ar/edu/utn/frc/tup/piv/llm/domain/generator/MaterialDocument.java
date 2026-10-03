package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import java.util.UUID;

/**
 * Documento activo del curso-cohorte, tal como lo ve el generador.
 *
 * @param id identificador del documento
 * @param name nombre del documento
 * @param pageCount cantidad de páginas
 */
public record MaterialDocument(UUID id, String name, int pageCount) { }
