package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.TranscriptNotFoundException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

class VideoCaptionParserTest {
  private static final String VIDEO_URL = "https://youtu.be/0IxXZPJA3mU";

  private final ObjectMapper mapper = new ObjectMapper();
  private final VideoCaptionParser parser = new VideoCaptionParser(mapper);

  private JsonNode tracks(String json) {
    try {
      return mapper.readTree(json).path("captionTracks");
    } catch (Exception parseFailure) {
      throw new IllegalStateException(parseFailure);
    }
  }

  @Test
  void selectsTheManualTrackInThePreferredLanguage() {
    JsonNode captionTracks =
        tracks(
            "{\"captionTracks\":["
                + "{\"baseUrl\":\"https://t?en\",\"languageCode\":\"en\",\"kind\":\"asr\"},"
                + "{\"baseUrl\":\"https://t?es\",\"languageCode\":\"es\"}]}");

    assertThat(parser.selectTrackUrl(captionTracks, VIDEO_URL, "es"))
        .isEqualTo("https://t?es");
  }

  @Test
  void prefersThePreferredLanguageOverAnotherManualTrack() {
    JsonNode captionTracks =
        tracks(
            "{\"captionTracks\":["
                + "{\"baseUrl\":\"https://t?en\",\"languageCode\":\"en\"},"
                + "{\"baseUrl\":\"https://t?es\",\"languageCode\":\"es\"}]}");

    assertThat(parser.selectTrackUrl(captionTracks, VIDEO_URL, "es"))
        .isEqualTo("https://t?es");
  }

  @Test
  void fallsBackToTheAutomaticTrackInThePreferredLanguage() {
    JsonNode captionTracks =
        tracks(
            "{\"captionTracks\":["
                + "{\"baseUrl\":\"https://t?en\",\"languageCode\":\"en\"},"
                + "{\"baseUrl\":\"https://t?es\",\"languageCode\":\"es\",\"kind\":\"asr\"}]}");

    assertThat(parser.selectTrackUrl(captionTracks, VIDEO_URL, "es"))
        .isEqualTo("https://t?es");
  }

  @Test
  void fallsBackToTheManualTrackWhenThereIsNoLanguageMatch() {
    JsonNode captionTracks =
        tracks(
            "{\"captionTracks\":["
                + "{\"baseUrl\":\"https://t?asr\",\"languageCode\":\"fr\",\"kind\":\"asr\"},"
                + "{\"baseUrl\":\"https://t?manual\",\"languageCode\":\"pt\"}]}");

    assertThat(parser.selectTrackUrl(captionTracks, VIDEO_URL, "es"))
        .isEqualTo("https://t?manual");
  }

  @Test
  void fallsBackToTheFirstTrackWhenAllAreAutomatic() {
    JsonNode captionTracks =
        tracks("{\"captionTracks\":[{\"baseUrl\":\"https://t?asr\",\"kind\":\"asr\"}]}");

    assertThat(parser.selectTrackUrl(captionTracks, VIDEO_URL, "es"))
        .isEqualTo("https://t?asr");
  }

  @Test
  void aMissingCaptionArrayIsPermanent() {
    assertThatThrownBy(() -> parser.selectTrackUrl(null, VIDEO_URL, "es"))
        .isInstanceOf(TranscriptNotFoundException.class);
  }

  @Test
  void anEmptyCaptionArrayIsPermanent() {
    assertThatThrownBy(() -> parser.selectTrackUrl(tracks("{\"captionTracks\":[]}"), VIDEO_URL, "es"))
        .isInstanceOf(TranscriptNotFoundException.class);
  }

  @Test
  void aTrackWithoutBaseUrlIsPermanent() {
    JsonNode captionTracks = tracks("{\"captionTracks\":[{\"languageCode\":\"es\"}]}");

    assertThatThrownBy(() -> parser.selectTrackUrl(captionTracks, VIDEO_URL, "es"))
        .isInstanceOf(TranscriptNotFoundException.class);
  }

  @Test
  void decodesJson3EventsIntoPlainText() {
    String json3 =
        "{\"events\":[{\"segs\":[{\"utf8\":\"Hola \"},{\"utf8\":\"mundo\"}]},"
            + "{\"segs\":[{\"utf8\":\" de nuevo\"}]}]}";

    assertThat(parser.decodeCaptionTrack(json3, VIDEO_URL)).isEqualTo("Hola mundo de nuevo");
  }

  @Test
  void bracketedSoundMarksAreRemovedFromTheTranscript() {
    String json3 =
        "{\"events\":[{\"segs\":[{\"utf8\":\"[Música] Hola \"},{\"utf8\":\"[Aplausos] mundo\"}]}]}";

    assertThat(parser.decodeCaptionTrack(json3, VIDEO_URL)).isEqualTo("Hola mundo");
  }

  @Test
  void preservesBracketedCodeAndMathWhileRemovingSoundMarks() {
    String json3 = "{\"events\":[{\"segs\":[{\"utf8\":\"[Music] array[0] [x + 1] "
        + "word[Music] [Applause] [♪ Música ♫]\"}]}]}";

    assertThat(parser.decodeCaptionTrack(json3, VIDEO_URL))
        .isEqualTo("array[0] [x + 1] word[Music]");
  }

  @Test
  void malformedTrackBodyIsPermanent() {
    assertThatThrownBy(() -> parser.decodeCaptionTrack("no es json", VIDEO_URL))
        .isInstanceOf(TranscriptNotFoundException.class);
  }
}
