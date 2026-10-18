package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class YouTubeVideoIdTest {
  private static final String ID = "0IxXZPJA3mU";

  @Test
  void extractsTheIdFromAWatchUrl() {
    assertThat(YouTubeVideoId.parse("https://www.youtube.com/watch?v=" + ID)).isEqualTo(ID);
  }

  @Test
  void extractsTheIdFromAWatchUrlWithExtraParameters() {
    assertThat(YouTubeVideoId.parse("https://www.youtube.com/watch?app=desktop&v=" + ID + "&t=30"))
        .isEqualTo(ID);
  }

  @Test
  void extractsTheIdFromAShortUrl() {
    assertThat(YouTubeVideoId.parse("https://youtu.be/" + ID)).isEqualTo(ID);
  }

  @Test
  void extractsTheIdFromAMobileUrl() {
    assertThat(YouTubeVideoId.parse("https://m.youtube.com/watch?v=" + ID)).isEqualTo(ID);
  }

  @Test
  void extractsTheIdFromShorts() {
    assertThat(YouTubeVideoId.parse("https://www.youtube.com/shorts/" + ID)).isEqualTo(ID);
  }

  @Test
  void extractsTheIdFromEmbed() {
    assertThat(YouTubeVideoId.parse("https://www.youtube.com/embed/" + ID)).isEqualTo(ID);
  }

  @Test
  void extractsTheIdFromLive() {
    assertThat(YouTubeVideoId.parse("https://www.youtube.com/live/" + ID)).isEqualTo(ID);
  }

  @Test
  void acceptsABareId() {
    assertThat(YouTubeVideoId.parse(ID)).isEqualTo(ID);
  }

  @Test
  void decodesAPercentEncodedQueryValue() {
    // "%55" es 'U': el id 0IxXZPJA3mU percent-encoded.
    assertThat(YouTubeVideoId.parse("https://www.youtube.com/watch?v=0IxXZPJA3m%55"))
        .isEqualTo(ID);
  }

  @Test
  void rejectsAnArbitraryElevenCharPathOnYoutubeCom() {
    assertThatThrownBy(() -> YouTubeVideoId.parse("https://www.youtube.com/0123456789a"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void rejectsAUrlWithoutAVideoId() {
    assertThatThrownBy(() -> YouTubeVideoId.parse("https://www.youtube.com/playlist?list=abc"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void rejectsAnIdWithAnInvalidShape() {
    assertThatThrownBy(() -> YouTubeVideoId.parse("https://youtu.be/corto"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void rejectsAMalformedUrl() {
    assertThatThrownBy(() -> YouTubeVideoId.parse("ht tp://youtu.be/" + ID))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
