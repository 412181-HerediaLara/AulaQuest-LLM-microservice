package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class TranscriptTextNormalizerTest {

  @Test
  void stripsWebVttHeadersCuesAndTags() {
    String vtt =
        """
        WEBVTT

        00:00:00.000 --> 00:00:02.000
        <c>Hola</c> mundo

        00:00:02.000 --> 00:00:04.000
        Segunda linea
        """;

    assertThat(TranscriptTextNormalizer.normalize(vtt)).isEqualTo("Hola mundo Segunda linea");
  }

  @Test
  void stripsSrtIndexesAndTimestamps() {
    String srt =
        """
        1
        00:00:00,000 --> 00:00:02,000
        Primera frase

        2
        00:00:02,000 --> 00:00:04,000
        Segunda frase
        """;

    assertThat(TranscriptTextNormalizer.normalize(srt)).isEqualTo("Primera frase Segunda frase");
  }

  @Test
  void returnsPlainTextUnchanged() {
    assertThat(TranscriptTextNormalizer.normalize("  Texto plano  sin formato  "))
        .isEqualTo("Texto plano sin formato");
  }

  @Test
  void handlesNullAndBlank() {
    assertThat(TranscriptTextNormalizer.normalize(null)).isEmpty();
    assertThat(TranscriptTextNormalizer.normalize("   ")).isEmpty();
  }
}
