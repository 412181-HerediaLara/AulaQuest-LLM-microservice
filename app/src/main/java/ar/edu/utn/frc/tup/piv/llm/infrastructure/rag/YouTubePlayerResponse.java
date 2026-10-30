package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Locale;
import java.util.regex.Pattern;

/** Interpreta el player response de YouTube: pistas de captions, si el video es
 * reproducible y si la clave fue rechazada. Aísla el parseo del cliente innertube. */
final class YouTubePlayerResponse {

  /** Estado del player para un video reproducible con normalidad. */
  private static final String PLAYABLE_STATUS = "OK";

  /** Estado que pide confirmar que no es un bot, o un motivo de privacidad. */
  private static final String LOGIN_REQUIRED_STATUS = "LOGIN_REQUIRED";

  /** Indicios en {@code playabilityStatus.reason} de un video ilegible para siempre. */
  private static final Pattern PERMANENT_REASON =
      Pattern.compile(
          "\\b(private|age[- ]restricted|confirm your age|unavailable|removed|deleted"
              + "|not available|copyright)\\b");

  /** Reproducibilidad del video según el player. */
  enum Playability {
    /** Reproducible: el player trae (posiblemente vacío) {@code captionTracks}. */
    OK,
    /** El proveedor bloqueó o devolvió algo ilegible: transitorio. */
    BLOCKED,
    /** Video no disponible, eliminado o restringido: permanente. */
    UNAVAILABLE
  }

  /** Pistas de captions; vacío si el player no las expone. */
  private final JsonNode captionTracks;

  /** Reproducibilidad del video. */
  private final Playability videoPlayability;

  /** Indica si la clave fue rechazada (para reintentar con la del watch). */
  private final boolean rejected;

  private YouTubePlayerResponse(JsonNode tracksParam, Playability playabilityParam, boolean rejectedParam) {
    this.captionTracks = tracksParam;
    this.videoPlayability = playabilityParam;
    this.rejected = rejectedParam;
  }

  /** @return resultado para un 4xx del player: probar con la clave del watch */
  static YouTubePlayerResponse apiKeyRejected() {
    return new YouTubePlayerResponse(null, Playability.UNAVAILABLE, true);
  }

  /** @param body cuerpo del player response
   * @param mapper decoder JSON
   * @return el resultado del parseo; un cuerpo vacío o no-JSON es un bloqueo
   *     (síntoma del PO Token), no un video sin subtítulos */
  static YouTubePlayerResponse parse(String body, ObjectMapper mapper) {
    if (body == null || body.isBlank()) {
      return new YouTubePlayerResponse(null, Playability.BLOCKED, false);
    }
    JsonNode root;
    try {
      root = mapper.readTree(body);
    } catch (JsonProcessingException nonJson) {
      return new YouTubePlayerResponse(null, Playability.BLOCKED, false);
    }
    if (root == null) {
      return new YouTubePlayerResponse(null, Playability.BLOCKED, false);
    }
    String status = root.path("playabilityStatus").path("status").asText();
    if (PLAYABLE_STATUS.equals(status)) {
      JsonNode captionTracks =
          root.path("captions").path("playerCaptionsTracklistRenderer").path("captionTracks");
      return new YouTubePlayerResponse(
          captionTracks.isArray() ? captionTracks : mapper.createArrayNode(), Playability.OK, false);
    }
    if (LOGIN_REQUIRED_STATUS.equals(status)) {
      return new YouTubePlayerResponse(null, loginRequiredPlayability(root), false);
    }
    // ERROR, UNPLAYABLE, etc.: el video no está disponible; reintentar no lo
    // arregla.
    return new YouTubePlayerResponse(null, Playability.UNAVAILABLE, false);
  }

  /** @param root player response con {@code LOGIN_REQUIRED}
   * @return permanente si el motivo es privacidad/edad/indisponibilidad;
   *     transitorio si es la verificación de bot (que sí se puede superar) */
  private static Playability loginRequiredPlayability(JsonNode root) {
    JsonNode status = root.path("playabilityStatus");
    // Solo el texto visible: volcar el JSON del errorScreen haría coincidir
    // "age" con
    // "playerErrorMessageRenderer" y volvería permanente el bloqueo de bot.
    StringBuilder text = new StringBuilder(status.path("reason").asText(""));
    JsonNode errorScreen = status.path("errorScreen");
    errorScreen.findValuesAsText("simpleText").forEach(t -> text.append(' ').append(t));
    errorScreen.findValuesAsText("text").forEach(t -> text.append(' ').append(t));
    String reason = text.toString().toLowerCase(Locale.ROOT);
    return PERMANENT_REASON.matcher(reason).find() ? Playability.UNAVAILABLE : Playability.BLOCKED;
  }

  /** @return pistas de captions; vacío si no hay */
  JsonNode tracks() {
    return captionTracks;
  }

  /** @return reproducibilidad del video */
  Playability playability() {
    return videoPlayability;
  }

  /** @return si la clave fue rechazada */
  boolean keyRejected() {
    return rejected;
  }
}
