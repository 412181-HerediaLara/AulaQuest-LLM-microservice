package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** Obtener la transcripción de un video es un detalle de proveedor externo, no
 * una regla de negocio — se aísla detrás de un puerto (HU 4477, T4485). */
public interface VideoTranscriptPort {
  /** Extrae y concatena la transcripción de los subtítulos cerrados del video.
   * @param url URL del video
   * @return la transcripción en texto plano
   * @throws TranscriptNotFoundException si el video no tiene subtítulos o no
   *     es accesible (error permanente) */
  String extractTranscript(String url);
}
