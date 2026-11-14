package ar.edu.utn.frc.tup.piv.llm.domain.help;

import java.util.UUID;

/**
 * Contenido de una imagen de paso tal como se guarda y se sirve.
 *
 * @param imageId identificador de la imagen
 * @param contentType image/webp, image/png o image/jpeg
 * @param sha256 hash del contenido en hexadecimal minúscula
 * @param bytes contenido del archivo
 */
public record HelpImageContent(UUID imageId, String contentType, String sha256, byte[] bytes) { }
