package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** Objeto descargado del almacenamiento junto con su huella (#7606). El
 * SHA-256 se calcula mientras se lee el cuerpo, así que no hace falta una
 * segunda pasada sobre los bytes para verificar la integridad.
 * @param bytes contenido descargado
 * @param sha256 SHA-256 hexadecimal en minúsculas de {@code bytes} */
public record DownloadedObject(byte[] bytes, String sha256) { }
