package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.TranscriptNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VideoTranscriptPort;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/** Adaptador de {@link VideoTranscriptPort} (HU 4477, T4485): descarga la página
 * del video y su pista de subtítulos por HTTP; {@link VideoCaptionParser} hace
 * la interpretación. Un 4xx del origen se traduce a error permanente (CA4). */
@Component
public class VideoTranscriptExtractionAdapter implements VideoTranscriptPort {
  /** Formato de descarga que expone la pista como eventos JSON. */
  private static final String JSON3_FORMAT = "fmt=json3";

  /** Cliente HTTP hacia el proveedor de video. */
  private final RestClient client;

  /** Interpreta el JSON de la página y del track. */
  private final VideoCaptionParser parser;

  /** @param timeoutMsParam timeout de red en milisegundos
   * @param parserParam intérprete de subtítulos */
  public VideoTranscriptExtractionAdapter(
      @Value("${llm.rag.extraction-timeout-ms:10000}") int timeoutMsParam,
      VideoCaptionParser parserParam) {
    SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
    factory.setConnectTimeout(timeoutMsParam);
    factory.setReadTimeout(timeoutMsParam);
    this.client = RestClient.builder().requestFactory(factory).build();
    this.parser = parserParam;
  }

  /** @param url URL del video
   * @return la transcripción concatenada y limpia
   * @throws TranscriptNotFoundException si el video no expone subtítulos */
  @Override
  public String extractTranscript(String url) {
    String page = fetch(url);
    String trackUrl = parser.selectTrackUrl(page, url);
    String transcript = parser.decodeCaptionTrack(fetch(withJson3(trackUrl)), url);
    if (transcript.isBlank()) {
      throw new TranscriptNotFoundException(url);
    }
    return transcript;
  }

  /** Descarga una URL, traduciendo un 4xx del origen a error permanente; un 5xx
   * o un fallo de red se propaga para que el clasificador lo reintente.
   * @param url URL a descargar
   * @return el cuerpo de la respuesta */
  private String fetch(String url) {
    try {
      String body = client.get().uri(url).retrieve().body(String.class);
      return body == null ? "" : body;
    } catch (RestClientResponseException responseFailure) {
      if (responseFailure.getStatusCode().is4xxClientError()) {
        throw new TranscriptNotFoundException(url, responseFailure);
      }
      throw responseFailure;
    }
  }

  /** @param trackUrl URL base de la pista
   * @return la URL con el parámetro de formato json3 */
  private String withJson3(String trackUrl) {
    return trackUrl + (trackUrl.contains("?") ? "&" : "?") + JSON3_FORMAT;
  }
}
