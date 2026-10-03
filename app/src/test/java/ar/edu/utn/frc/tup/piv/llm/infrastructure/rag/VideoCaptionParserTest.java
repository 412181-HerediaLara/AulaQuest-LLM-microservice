package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.TranscriptNotFoundException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

class VideoCaptionParserTest {
  private final VideoCaptionParser parser = new VideoCaptionParser(new ObjectMapper());

  private static final String PAGE_WITH_MANUAL_AND_ASR_TRACKS =
      "var x = {\"captionTracks\":["
          + "{\"baseUrl\":\"https://www.youtube.com/api/timedtext?asr=1\",\"kind\":\"asr\"},"
          + "{\"baseUrl\":\"https://www.youtube.com/api/timedtext?manual=1\"}]};";

  @Test
  void selectsTheManualTrackOverTheAutomaticOne() {
    assertThat(parser.selectTrackUrl(PAGE_WITH_MANUAL_AND_ASR_TRACKS, "http://v"))
        .isEqualTo("https://www.youtube.com/api/timedtext?manual=1");
  }

  @Test
  void fallsBackToTheAutomaticTrackWhenThereIsNoManualOne() {
    String page =
        "{\"captionTracks\":[{\"baseUrl\":\"https://t?asr=1\",\"kind\":\"asr\"}]}";
    assertThat(parser.selectTrackUrl(page, "http://v")).isEqualTo("https://t?asr=1");
  }

  @Test
  void aPageWithoutCaptionTracksIsPermanent() {
    assertThatThrownBy(() -> parser.selectTrackUrl("<html>sin pistas</html>", "http://v"))
        .isInstanceOf(TranscriptNotFoundException.class);
  }

  @Test
  void decodesJson3EventsIntoPlainText() {
    String json3 =
        "{\"events\":[{\"segs\":[{\"utf8\":\"Hola \"},{\"utf8\":\"mundo\"}]},"
            + "{\"segs\":[{\"utf8\":\" de nuevo\"}]}]}";
    assertThat(parser.decodeCaptionTrack(json3, "http://v")).isEqualTo("Hola mundo de nuevo");
  }

  @Test
  void malformedTrackBodyIsPermanent() {
    assertThatThrownBy(() -> parser.decodeCaptionTrack("no es json", "http://v"))
        .isInstanceOf(TranscriptNotFoundException.class);
  }
}
