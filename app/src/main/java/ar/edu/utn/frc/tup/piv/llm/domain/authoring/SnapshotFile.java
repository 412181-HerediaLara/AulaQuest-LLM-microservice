package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

/** Archivo del manifiesto que Prácticos envía a LLM.
 * @param path ruta relativa normalizada
 * @param content contenido UTF-8 completo
 * @param sha256 SHA-256 hexadecimal del contenido */
public record SnapshotFile(String path, String content, String sha256) { }
