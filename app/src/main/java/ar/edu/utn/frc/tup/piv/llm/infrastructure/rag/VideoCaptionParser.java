package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.TranscriptNotFoundException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/** Interpreta el JSON de subtítulos cerrados de un video: extrae las pistas
 * embebidas en la página, elige una y decodifica el track a texto plano
 * (HU 4477, T4485). */
@Component
public class VideoCaptionParser {
  /** Arreglo de pistas embebido en la página. Las pistas son objetos planos sin
   * corchetes anidados y las URLs van percent-encoded, así que el primer `]`
   * cierra el arreglo. */
  private static final Pattern CAPTION_TRACKS_PATTERN =
      Pattern.compile("\"captionTracks\":(\\[[^\\]]*\\])");

  /** Campo con la URL de descarga de una pista. */
  private static final String BASE_URL_FIELD = "baseUrl";
  /** Campo que distingue subtítulos automáticos de manuales. */
  private static final String KIND_FIELD = "kind";
  /** Valor de {@link #KIND_FIELD} para subtítulos automáticos. */
  private static final String AUTOMATIC_KIND = "asr";

  /** Decoder del JSON de la página y del track. */
  private final ObjectMapper mapper;

  /** @param mapperParam mapper Jackson para parsear el JSON */
  public VideoCaptionParser(ObjectMapper mapperParam) {
    this.mapper = mapperParam;
  }

  /** @param page HTML de la página del video
   * @param url URL del video, para el mensaje de error
   * @return la URL de descarga de la pista elegida */
  public String selectTrackUrl(String page, String url) {
    JsonNode tracks = parseCaptionTracks(page, url);
    if (!tracks.isArray() || tracks.isEmpty()) {
      throw new TranscriptNotFoundException(url);
    }
    JsonNode chosen = firstManualTrack(tracks, url);
    String baseUrl = chosen.path(BASE_URL_FIELD).asText();
    if (baseUrl.isBlank()) {
      throw new TranscriptNotFoundException(url);
    }
    return baseUrl;
  }

  /** @param body cuerpo json3 del track
   * @param url URL del video, para el mensaje de error
   * @return la transcripción concatenada y limpia */
  public String decodeCaptionTrack(String body, String url) {
    try {
      JsonNode events = mapper.readTree(body).path("events");
      StringBuilder transcript = new StringBuilder();
      for (JsonNode event : events) {
        for (JsonNode segment : event.path("segs")) {
          transcript.append(segment.path("utf8").asText(""));
        }
      }
      return cleanTranscript(transcript.toString());
    } catch (Exception parseFailure) {
      throw new TranscriptNotFoundException(url, parseFailure);
    }
  }

  private JsonNode parseCaptionTracks(String page, String url) {
    Matcher matcher = CAPTION_TRACKS_PATTERN.matcher(page);
    if (!matcher.find()) {
      throw new TranscriptNotFoundException(url);
    }
    try {
      return mapper.readTree(matcher.group(1));
    } catch (Exception parseFailure) {
      throw new TranscriptNotFoundException(url, parseFailure);
    }
  }

  private JsonNode firstManualTrack(JsonNode tracks, String url) {
    JsonNode fallback = tracks.get(0);
    for (JsonNode track : tracks) {
      if (!AUTOMATIC_KIND.equals(track.path(KIND_FIELD).asText())) {
        return track;
      }
    }
    if (fallback == null) {
      throw new TranscriptNotFoundException(url);
    }
    return fallback;
  }

  private String cleanTranscript(String text) {
    return text.replace("\r\n", "\n")
        .replace('\n', ' ')
        .replaceAll("[\\t\\x0B\\f]+", " ")
        .replaceAll(" +", " ")
        .trim();
  }
}
