package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** Descarga el binario de un material desde la URL prefirmada de solo lectura
 * que publica Cursos en {@code COURSE_MATERIAL_PUBLISHED.object.uri}. Es un
 * GET HTTP directo al almacenamiento: no adjunta el token M2M ni pasa por el
 * API Gateway (contrato de ingesta por referencia, HU #3964 / T17). */
public interface ObjectDownloadPort {

  /** @param presignedUrl URL prefirmada de lectura vigente (30 min)
   * @param traceparent contexto de traza a propagar, o {@code null}
   * @param requestId identificador de correlación a propagar
   * @return los bytes del documento y su SHA-256, calculado al leerlos
   * @throws ObjectDownloadException si la descarga falla, se rechaza o supera el tope */
  DownloadedObject download(String presignedUrl, String traceparent, String requestId);
}
