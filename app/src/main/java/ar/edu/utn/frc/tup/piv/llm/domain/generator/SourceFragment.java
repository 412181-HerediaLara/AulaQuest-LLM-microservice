package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import java.util.UUID;

// Copia del fragmento del material que respalda una pregunta.
/** @param id fragmento
 * @param documentId documento de origen
 * @param documentName nombre del documento
 * @param pageNumber página de origen
 * @param chunkIndex posición dentro del documento
 * @param text texto del fragmento */
public record SourceFragment(
    UUID id, UUID documentId, String documentName, int pageNumber, int chunkIndex, String text) { }
