package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

/** Cambio propuesto para un archivo.
 * @param operation tipo de cambio
 * @param path ruta relativa normalizada
 * @param beforeSha256 hash del contenido en el snapshot; {@code null} en CREATE
 * @param afterContent contenido final; {@code null} en DELETE */
public record AuthoringOperation(
    AuthoringOperationKind operation, String path, String beforeSha256, String afterContent) { }
