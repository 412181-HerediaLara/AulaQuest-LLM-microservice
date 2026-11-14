package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class HelpMarkdownIngestionTest {

  @Test
  void aZipIsRecognizedByItsLocalFileSignature() {
    assertThat(HelpMarkdownIngestion.isZip(new byte[] {'P', 'K', 3, 4, 0})).isTrue();
    assertThat(HelpMarkdownIngestion.isZip(new byte[] {'P', 'K', 3, 4})).isTrue();
    assertThat(HelpMarkdownIngestion.isZip(new byte[] {'P', 'K', 5, 6})).isTrue();
  }

  @Test
  void nothingElseIsTakenForAZip() {
    assertThat(HelpMarkdownIngestion.isZip((byte[]) null)).isFalse();
    assertThat(HelpMarkdownIngestion.isZip(new byte[0])).isFalse();
    assertThat(HelpMarkdownIngestion.isZip(new byte[] {'P', 'K', 3})).isFalse();
    assertThat(HelpMarkdownIngestion.isZip(new byte[] {'%', 'P', 'D', 'F', '-'})).isFalse();
    assertThat(HelpMarkdownIngestion.isZip(new byte[] {'P', 'K', 3, 5})).isFalse();
  }
}
