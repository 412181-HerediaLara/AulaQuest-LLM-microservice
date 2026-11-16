package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpImageInspector.Inspection;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

class HelpImageInspectorTest {

  @Test
  void readsWebpDimensionsAndHash() {
    Inspection inspection = HelpImageInspector.inspect(HelpMarkdownFixture.webp(640, 480));

    assertThat(inspection.valid()).isTrue();
    assertThat(inspection.contentType()).isEqualTo("image/webp");
    assertThat(inspection.width()).isEqualTo(640);
    assertThat(inspection.height()).isEqualTo(480);
    assertThat(inspection.sha256()).matches("[0-9a-f]{64}");
  }

  @Test
  void readsLossyAndExtendedWebpHeaders() {
    byte[] lossy = HelpMarkdownFixture.webp(1, 1);
    System.arraycopy("VP8 ".getBytes(StandardCharsets.US_ASCII), 0, lossy, 12, 4);
    lossy[23] = (byte) 0x9d;
    lossy[24] = 0x01;
    lossy[25] = 0x2a;
    lossy[26] = (byte) 0x90;
    lossy[27] = 0x01;
    lossy[28] = (byte) 0xc8;
    lossy[29] = 0x00;
    byte[] extended = HelpMarkdownFixture.webp(1, 1);
    System.arraycopy("VP8X".getBytes(StandardCharsets.US_ASCII), 0, extended, 12, 4);
    extended[24] = 0x7f;
    extended[27] = 0x3f;

    Inspection first = HelpImageInspector.inspect(lossy);
    Inspection second = HelpImageInspector.inspect(extended);

    assertThat(first.valid()).isTrue();
    assertThat(first.width()).isEqualTo(400);
    assertThat(first.height()).isEqualTo(200);
    assertThat(second.width()).isEqualTo(128);
    assertThat(second.height()).isEqualTo(64);
  }

  @Test
  void rejectsAWebpWithAnUnknownOrBrokenHeader() {
    byte[] unknown = HelpMarkdownFixture.webp(1, 1);
    System.arraycopy("ALPH".getBytes(StandardCharsets.US_ASCII), 0, unknown, 12, 4);
    byte[] badLossless = HelpMarkdownFixture.webp(1, 1);
    badLossless[20] = 0;
    byte[] badLossy = HelpMarkdownFixture.webp(1, 1);
    System.arraycopy("VP8 ".getBytes(StandardCharsets.US_ASCII), 0, badLossy, 12, 4);
    byte[] truncated = Arrays.copyOf(HelpMarkdownFixture.webp(1, 1), 20);

    for (byte[] bytes : new byte[][] {unknown, badLossless, badLossy, truncated}) {
      assertThat(HelpImageInspector.inspect(bytes).errorCode()).isEqualTo(HelpImageInspector.INVALID_FORMAT);
    }
  }

  @Test
  void readsPngAndJpegDimensionsWithImageIo() {
    Inspection png = HelpImageInspector.inspect(HelpMarkdownFixture.png(30, 20));
    Inspection jpeg = HelpImageInspector.inspect(HelpMarkdownFixture.jpeg(15, 25));

    assertThat(png.valid()).isTrue();
    assertThat(png.contentType()).isEqualTo("image/png");
    assertThat(png.width()).isEqualTo(30);
    assertThat(png.height()).isEqualTo(20);
    assertThat(jpeg.valid()).isTrue();
    assertThat(jpeg.contentType()).isEqualTo("image/jpeg");
    assertThat(jpeg.width()).isEqualTo(15);
    assertThat(jpeg.height()).isEqualTo(25);
  }

  @Test
  void sameBytesGiveTheSameHash() {
    assertThat(HelpImageInspector.inspect(HelpMarkdownFixture.webp(2, 2)).sha256())
        .isEqualTo(HelpImageInspector.inspect(HelpMarkdownFixture.webp(2, 2)).sha256())
        .isNotEqualTo(HelpImageInspector.inspect(HelpMarkdownFixture.webp(3, 3)).sha256());
  }

  @Test
  void rejectsAnUnknownSignature() {
    byte[] gif = "GIF89a....".getBytes(StandardCharsets.US_ASCII);

    for (byte[] bytes : new byte[][] {gif, new byte[0], null, new byte[] {1, 2}}) {
      Inspection inspection = HelpImageInspector.inspect(bytes);
      assertThat(inspection.valid()).isFalse();
      assertThat(inspection.errorCode()).isEqualTo("IMAGE_INVALID_FORMAT");
      assertThat(inspection.contentType()).isNull();
    }
  }

  @Test
  void rejectsASignatureWithAnUnreadableBody() {
    byte[] png = HelpMarkdownFixture.png(10, 10);
    byte[] broken = Arrays.copyOf(png, 12);

    Inspection inspection = HelpImageInspector.inspect(broken);

    assertThat(inspection.errorCode()).isEqualTo("IMAGE_INVALID_FORMAT");
    assertThat(inspection.contentType()).isEqualTo("image/png");
  }

  @Test
  void rejectsMoreThanOneMegabyte() {
    byte[] big = Arrays.copyOf(HelpMarkdownFixture.webp(1, 1), HelpImageInspector.MAX_BYTES + 1);

    Inspection inspection = HelpImageInspector.inspect(big);

    assertThat(inspection.errorCode()).isEqualTo(HelpImageInspector.TOO_LARGE);
    assertThat(HelpImageInspector.inspect(Arrays.copyOf(HelpMarkdownFixture.webp(1, 1), HelpImageInspector.MAX_BYTES)).valid())
        .isTrue();
  }

  @Test
  void rejectsMoreThan2000PixelsOnASide() {
    assertThat(HelpImageInspector.inspect(HelpMarkdownFixture.webp(2001, 10)).errorCode())
        .isEqualTo("IMAGE_TOO_LARGE");
    assertThat(HelpImageInspector.inspect(HelpMarkdownFixture.png(10, 2001)).errorCode()).isEqualTo("IMAGE_TOO_LARGE");
    assertThat(HelpImageInspector.inspect(HelpMarkdownFixture.webp(2000, 2000)).valid()).isTrue();
  }
}
