package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

/** Proposed change for one file.
 * @param operation change kind
 * @param path normalized relative path
 * @param beforeSha256 snapshot content hash; {@code null} in CREATE
 * @param afterContent final content; {@code null} in DELETE */
public record AuthoringOperation(
    AuthoringOperationKind operation, String path, String beforeSha256, String afterContent) { }
