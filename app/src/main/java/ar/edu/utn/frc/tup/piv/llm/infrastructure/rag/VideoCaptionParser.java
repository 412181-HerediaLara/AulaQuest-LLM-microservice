package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.TranscriptNotFoundException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

/** Interpreta el player response de YouTube: elige una pista de subtítulos
 * cerrados y decodifica el track json3 a texto plano (HU 4477, T4485). */
@Component
public class VideoCaptionParser {

  /** Campo con la URL de descarga de una pista. */
  private static final String BASE_URL_FIELD = "baseUrl";
  /** Campo que distingue subtítulos automáticos de manuales. */
  private static final String KIND_FIELD = "kind";
  /** Campo con el idioma ISO 639-1 de la pista. */
  private static final String LANGUAGE_CODE_FIELD = "languageCode";
  /** Valor de {@link #KIND_FIELD} para subtítulos automáticos. */
  private static final String AUTOMATIC_KIND = "asr";

  /** Decoder del player response y del track. */
  private final ObjectMapper mapper;

  /** @param mapperParam mapper Jackson para parsear el JSON */
  public VideoCaptionParser(ObjectMapper mapperParam) {
    this.mapper = mapperParam;
  }

  /** @param captionTracks arreglo {@code captionTracks} del player response
   * @param url URL del video, para el mensaje de error
   * @param preferredLanguage idioma ISO 639-1 preferido, o {@code null}
   * @return la URL de descarga de la pista elegida */
  public String selectTrackUrl(JsonNode captionTracks, String url, String preferredLanguage) {
    if (captionTracks == null || !captionTracks.isArray() || captionTracks.isEmpty()) {
      throw new TranscriptNotFoundException(url);
    }
    JsonNode chosen = byLanguage(captionTracks, preferredLanguage);
    if (chosen == null) {
      chosen = firstManualTrack(captionTracks);
    }
    if (chosen == null) {
      chosen = captionTracks.get(0);
    }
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

  /** @param tracks pistas del player
   * @param language idioma preferido, o {@code null}
   * @return la pista manual del idioma, o cualquier pista del idioma, o
   *     {@code null} */
  private JsonNode byLanguage(JsonNode tracks, String language) {
    if (language == null || language.isBlank()) {
      return null;
    }
    JsonNode manual = matchingLanguage(tracks, language, true);
    return manual != null ? manual : matchingLanguage(tracks, language, false);
  }

  /** @param tracks pistas del player
   * @param language idioma buscado
   * @param manualOnly si solo se admiten pistas no automáticas
   * @return la primera pista que cumple, o {@code null} */
  private JsonNode matchingLanguage(JsonNode tracks, String language, boolean manualOnly) {
    for (JsonNode track : tracks) {
      if (language.equalsIgnoreCase(track.path(LANGUAGE_CODE_FIELD).asText())
          && (!manualOnly || !AUTOMATIC_KIND.equals(track.path(KIND_FIELD).asText()))) {
        return track;
      }
    }
    return null;
  }

  /** @param tracks pistas del player
   * @return la primera pista manual, o {@code null} si todas son automáticas */
  private JsonNode firstManualTrack(JsonNode tracks) {
    for (JsonNode track : tracks) {
      if (!AUTOMATIC_KIND.equals(track.path(KIND_FIELD).asText())) {
        return track;
      }
    }
    return null;
  }

  /** @param text transcripción cruda
   * @return la transcripción sin marcas entre corchetes (por ejemplo
   *     {@code [Música]}) y con espacios normalizados */
  private String cleanTranscript(String text) {
    return text.replace("\r\n", "\n")
        .replace('\n', ' ')
        .replaceAll("(?<![\\p{L}\\p{N}])\\[[\\p{L} ♪♫♬♩]{1,40}\\](?![\\p{L}\\p{N}])", " ")
        .replaceAll("[\\t\\x0B\\f]+", " ")
        .replaceAll(" +", " ")
        .trim();
  }
}
