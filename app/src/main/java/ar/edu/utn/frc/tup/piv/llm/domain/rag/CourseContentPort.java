package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.UUID;

/** Descarga el contenido de un material del curso desde Cursos, siempre a
 * través del API Gateway con token M2M (regla de plataforma: nunca se ataca el
 * almacenamiento ni los puertos internos de otro servicio). */
public interface CourseContentPort {

  /** @param organizationId organización dueña del curso
   * @param path ruta de descarga del binario (downloadUrl del material)
   * @param traceparent contexto de traza a propagar, o {@code null}
   * @param requestId identificador de correlación a propagar
   * @return los bytes del documento
   * @throws CourseContentException si la descarga falla o supera el tope */
  byte[] downloadDocument(UUID organizationId, String path, String traceparent, String requestId);

  /** @param organizationId organización dueña del curso
   * @param path ruta de transcripción del video
   * @param traceparent contexto de traza a propagar, o {@code null}
   * @param requestId identificador de correlación a propagar
   * @return el texto de la transcripción, tal como lo devuelve Cursos
   * @throws CourseContentException si la descarga falla o supera el tope */
  String downloadTranscript(UUID organizationId, String path, String traceparent, String requestId);
}
