package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.OutboundUrlGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TranscriptNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.YouTubeUrl;

/** La URL de la pista sale del JSON del proveedor: en producción solo se
 * descarga si apunta a YouTube, no a cualquier host público. */
final class TrackHostGuard {

  private TrackHostGuard() { }

  /** @param policy política de destinos del adaptador
   * @param trackUrl URL de la pista elegida
   * @param videoUrl URL del video, para el mensaje de error
   * @throws TranscriptNotFoundException si el host de la pista no es de YouTube */
  static void require(
      OutboundUrlGuard.DestinationPolicy policy, String trackUrl, String videoUrl) {
    if (policy == OutboundUrlGuard.DestinationPolicy.PUBLIC_ONLY
        && !YouTubeUrl.isSupported(trackUrl)) {
      throw new TranscriptNotFoundException(
          videoUrl,
          new IllegalStateException("La pista de subtítulos no está en un host de YouTube"));
    }
  }
}
