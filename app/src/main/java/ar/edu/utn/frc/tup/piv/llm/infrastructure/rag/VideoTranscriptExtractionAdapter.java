package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.OutboundUrlGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TranscriptBlockedException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TranscriptNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TransientHttpStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VideoTranscriptPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.YouTubeVideoId;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/** Adaptador de {@link VideoTranscriptPort}: obtiene las pistas de captions del
 * player innertube (cliente ANDROID) y descarga el track elegido como json3.
 * Cada descarga valida el destino con {@link OutboundUrlGuard} y sigue los
 * redirects a mano. */
@Component
public class VideoTranscriptExtractionAdapter implements VideoTranscriptPort {
  /** Registro de las descargas y sus fallos. */
  private static final Logger LOG = LoggerFactory.getLogger(VideoTranscriptExtractionAdapter.class);

  /** Formato de descarga que expone la pista como eventos JSON. */
  private static final String JSON3_FORMAT = "fmt=json3";

  /** Header con la location del siguiente salto. */
  private static final String LOCATION_HEADER = "Location";

  /** Parámetro de formato de la URL de la pista, que se reemplaza por json3. */
  private static final String FORMAT_PARAM_PREFIX = "fmt=";

  /** Cliente HTTP hacia el proveedor de video. */
  private final RestClient client;

  /** Obtiene las pistas de captions del player innertube. */
  private final YouTubeInnertubeClient innertube;

  /** Interpreta el player response y el track. */
  private final VideoCaptionParser parser;

  /** Destinos admitidos al descargar. En producción siempre pública. */
  private final OutboundUrlGuard.DestinationPolicy destinationPolicy;

  /** Tope de bytes aceptado para el cuerpo descargado (evita OOM). */
  private final int maxBodyBytes;

  /** @param timeoutMsParam timeout de red en milisegundos
   * @param maxBodyBytesParam tope de bytes del cuerpo descargado
   * @param parserParam intérprete de subtítulos
   * @param innertubeParam cliente del player innertube */
  @Autowired
  public VideoTranscriptExtractionAdapter(
      @Value("${llm.rag.extraction-timeout-ms:10000}") int timeoutMsParam,
      @Value("${llm.rag.max-upload-bytes:26214400}") int maxBodyBytesParam,
      VideoCaptionParser parserParam,
      YouTubeInnertubeClient innertubeParam) {
    this(
        timeoutMsParam,
        maxBodyBytesParam,
        parserParam,
        innertubeParam,
        OutboundUrlGuard.DestinationPolicy.PUBLIC_ONLY);
  }

  /** Visible para tests: el servidor de pruebas escucha en loopback.
   * @param timeoutMsParam timeout de red en milisegundos
   * @param maxBodyBytesParam tope de bytes del cuerpo descargado
   * @param parserParam intérprete de subtítulos
   * @param innertubeParam cliente del player innertube
   * @param destinationPolicyParam destinos admitidos */
  VideoTranscriptExtractionAdapter(
      int timeoutMsParam,
      int maxBodyBytesParam,
      VideoCaptionParser parserParam,
      YouTubeInnertubeClient innertubeParam,
      OutboundUrlGuard.DestinationPolicy destinationPolicyParam) {
    this.client = RestClient.builder().requestFactory(withoutRedirects(timeoutMsParam)).build();
    this.innertube = innertubeParam;
    this.parser = parserParam;
    this.destinationPolicy = destinationPolicyParam;
    this.maxBodyBytes = maxBodyBytesParam;
  }

  /** @param url URL del video
   * @param preferredLanguage idioma ISO 639-1 preferido, o {@code null}
   * @return la transcripción concatenada y limpia
   * @throws TranscriptNotFoundException si el video no expone subtítulos
   * @throws TranscriptBlockedException si el proveedor limita la descarga */
  @Override
  public String extractTranscript(String url, String preferredLanguage) {
    String videoId = parseVideoId(url);
    JsonNode captionTracks = innertube.fetchCaptionTracks(videoId, preferredLanguage);
    String trackUrl = parser.selectTrackUrl(captionTracks, url, preferredLanguage);
    TrackHostGuard.require(destinationPolicy, trackUrl, url);
    String transcript = parser.decodeCaptionTrack(fetch(withJson3(trackUrl), url), url);
    if (transcript.isBlank()) {
      throw new TranscriptNotFoundException(url);
    }
    return transcript;
  }

  /** @param url URL del video
   * @return el id de YouTube
   * @throws TranscriptNotFoundException si la URL no trae un id válido */
  private String parseVideoId(String url) {
    try {
      return YouTubeVideoId.parse(url);
    } catch (IllegalArgumentException invalidVideoUrl) {
      throw new TranscriptNotFoundException(url, invalidVideoUrl);
    }
  }

  /** Descarga una URL: un 4xx es permanente y un 429/5xx o fallo de red se
   * reintenta. Cada salto de redirect se revalida antes de emitirse.
   *
   * @param url URL a descargar
   * @param videoUrl URL original del video para el diagnóstico
   * @return el cuerpo de la respuesta */
  private String fetch(String url, String videoUrl) {
    String current = url;
    for (int hop = 0; hop <= OutboundUrlGuard.MAX_REDIRECTS; hop++) {
      TrackHostGuard.require(destinationPolicy, current, videoUrl);
      requirePublicUrl(current);
      RawResponse response = requestOnce(current);
      if (!OutboundUrlGuard.isRedirect(response.status().value())) {
        return readBounded(current, response);
      }
      // El cuerpo se cierra antes de resolver el salto: un Location ausente o
      // inválido ya no puede dejar la conexión del 3xx tomada del pool.
      closeUnreadBody(current, response);
      current = nextHop(current, response);
    }
    throw new TranscriptNotFoundException(
        url, new IllegalStateException("Se superó el máximo de redirects"));
  }

  /** Cierra un cuerpo que no llega a leerse (3xx o error) para no dejar la
   * conexión tomada del pool.
   *
   * @param url destino al que corresponde el cuerpo, solo para el diagnóstico
   * @param response respuesta inspeccionada */
  private void closeUnreadBody(String url, RawResponse response) {
    try {
      response.body().close();
    } catch (IOException closeFailure) {
      // El 3xx ya se resolvió con el header Location y el error ya se tradujo a
      // excepción, así que un cierre fallido no invalida la decisión: solo
      // queda
      // por recuperarse del pool antes.
      LOG.debug("No se pudo cerrar el cuerpo no leído de {}", url, closeFailure);
    }
  }

  /** Lee el cuerpo acotado al tope, sobre el stream crudo.
   * @param url destino ya validado
   * @param response respuesta del origen
   * @return el cuerpo como texto UTF-8
   * @throws TranscriptNotFoundException si no se lee o supera el tope
   * @throws TranscriptBlockedException si el cuerpo viene vacío */
  private String readBounded(String url, RawResponse response) {
    try (InputStream stream = response.body()) {
      byte[] read = stream.readNBytes(maxBodyBytes + 1);
      if (read.length > maxBodyBytes) {
        throw new TranscriptNotFoundException(
            url, new IllegalStateException("La transcripción supera el tamaño máximo permitido"));
      }
      String body = new String(read, StandardCharsets.UTF_8);
      if (body.isBlank()) {
        // Un 200/204 con cuerpo vacío es el síntoma clásico del PO Token / rate
        // limit: se reintenta con backoff, no es un track legítimo sin texto.
        throw new TranscriptBlockedException("track vacío");
      }
      return body;
    } catch (IOException readFailure) {
      throw new TranscriptNotFoundException(url, readFailure);
    }
  }

  /** Traduce una respuesta de error al fallo que espera el worker: un 4xx es
   * permanente y un 429/5xx se reintenta. El cuerpo del error no se lee.
   *
   * @param url destino ya validado
   * @param response respuesta 4xx/5xx
   * @return la excepción a propagar */
  private RuntimeException asHttpFailure(String url, RawResponse response) {
    closeUnreadBody(url, response);
    int status = response.status().value();
    RestClientResponseException failure =
        new RestClientResponseException(
            url,
            response.status().value(),
            response.status().toString(),
            new HttpHeaders(response.headers()),
            null,
            StandardCharsets.UTF_8);
    if (TransientHttpStatus.isTransient(status)) {
      return new TranscriptBlockedException("track " + status, failure);
    }
    return new TranscriptNotFoundException(url, failure);
  }

  /** Emite una sola petición, sin seguir redirects y con el cuerpo abierto.
   *
   * @param url destino ya validado
   * @return la respuesta cruda del origen
   * @throws TranscriptNotFoundException si el origen responde 4xx
   * @throws TranscriptBlockedException si responde 429/5xx, para que se reintente */
  private RawResponse requestOnce(String url) {
    RawResponse response =
        client
            .get()
            .uri(url)
            .accept(MediaType.ALL)
            .exchange(
                (request, raw) ->
                    new RawResponse(raw.getStatusCode(), raw.getHeaders(), raw.getBody()),
                false);
    if (response.status().isError()) {
      throw asHttpFailure(url, response);
    }
    return response;
  }

  /** @param current URL que originó el 3xx
   * @param response respuesta de redirección
   * @return URL del siguiente salto, aún sin validar */
  private String nextHop(String current, RawResponse response) {
    String location = response.headers().getFirst(LOCATION_HEADER);
    if (location == null || location.isBlank()) {
      throw new TranscriptNotFoundException(
          current, new IllegalStateException("Redirección sin Location"));
    }
    try {
      return OutboundUrlGuard.resolveNextHop(current, location);
    } catch (IllegalArgumentException rejectedLocation) {
      throw new TranscriptNotFoundException(current, rejectedLocation);
    }
  }

  /** @param url destino a validar
   * @return la URL normalizada
   * @throws TranscriptNotFoundException si el destino no es una URL pública; es
   *     permanente, así que el job va directo a la Dead-Letter Queue */
  private String requirePublicUrl(String url) {
    try {
      return OutboundUrlGuard.requirePublicHttpUrl(url, destinationPolicy).toString();
    } catch (IllegalArgumentException rejectedUrl) {
      throw new TranscriptNotFoundException(url, rejectedUrl);
    }
  }

  /** @param timeoutMsParam timeout de red en milisegundos
   * @return request factory que no sigue redirects y aplica timeout */
  private static ClientHttpRequestFactory withoutRedirects(int timeoutMsParam) {
    JdkClientHttpRequestFactory factory =
        new JdkClientHttpRequestFactory(
            HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofMillis(timeoutMsParam))
                .build());
    factory.setReadTimeout(Duration.ofMillis(timeoutMsParam));
    return factory;
  }

  /** Reemplaza cualquier {@code fmt=} previo por json3: la URL de la pista del
   * player puede traer un formato por defecto (srv3) que devuelve XML.
   *
   * @param trackUrl URL base de la pista
   * @return la URL con el parámetro de formato json3 */
  private String withJson3(String trackUrl) {
    int queryStart = trackUrl.indexOf('?');
    String base = queryStart < 0 ? trackUrl : trackUrl.substring(0, queryStart);
    StringBuilder query = new StringBuilder();
    if (queryStart >= 0) {
      for (String part : trackUrl.substring(queryStart + 1).split("&")) {
        if (part.isEmpty() || part.startsWith(FORMAT_PARAM_PREFIX)) {
          continue;
        }
        if (query.length() > 0) {
          query.append('&');
        }
        query.append(part);
      }
    }
    if (query.length() > 0) {
      query.append('&');
    }
    query.append(JSON3_FORMAT);
    return base + "?" + query;
  }

  /** Respuesta cruda del origen, con el cuerpo abierto como stream.
   *
   * @param status código HTTP devuelto por el origen
   * @param headers cabeceras de la respuesta
   * @param body cuerpo abierto, que el consumidor debe cerrar */
  private record RawResponse(
      HttpStatusCode status,
      MultiValueMap<String, String> headers,
      InputStream body) {
  }
}
