package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** IMP-09 — el consumidor solo admite URLs de YouTube para un VIDEO. */
class YouTubeUrlTest {

  @Test
  void acceptsTheKnownHostsAndTheirSubdomains() {
    assertThat(YouTubeUrl.isSupported("https://www.youtube.com/watch?v=abc")).isTrue();
    assertThat(YouTubeUrl.isSupported("http://youtu.be/abc")).isTrue();
    assertThat(YouTubeUrl.isSupported("https://m.youtube.com/watch?v=abc")).isTrue();
    assertThat(YouTubeUrl.isSupported("https://canal.youtube.com/video/1")).isTrue();
  }

  @Test
  void rejectsAnySchemeOtherThanHttpOrHttps() {
    assertThat(YouTubeUrl.isSupported("ftp://youtube.com/watch?v=abc")).isFalse();
    assertThat(YouTubeUrl.isSupported("mailto:x@youtube.com")).isFalse();
  }

  @Test
  void rejectsAStringThatIsNotAUri() {
    assertThat(YouTubeUrl.isSupported("http://you tube.com/watch?v=abc")).isFalse();
  }

  @Test
  void rejectsAUrlWithoutAHost() {
    assertThat(YouTubeUrl.isSupported("https:///sin-host")).isFalse();
  }

  @Test
  void rejectsAHostThatIsNotYouTubeOrASubdomainSuffix() {
    assertThat(YouTubeUrl.isSupported("https://example.com/watch?v=abc")).isFalse();
    assertThat(YouTubeUrl.isSupported("https://youtube.com.evil.example/x")).isFalse();
  }
}
