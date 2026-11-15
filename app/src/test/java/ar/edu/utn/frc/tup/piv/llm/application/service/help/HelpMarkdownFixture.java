package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.imageio.ImageIO;

/** Paquetes de manual armados en memoria para los tests del lector Markdown. */
final class HelpMarkdownFixture {

  /** Portada que declara la audiencia de alumnos. */
  static final String COVER = "MANUAL DE AYUDA PARA ESTUDIANTES";

  /** Recurso con el Markdown canónico del manual de prueba. */
  private static final String RESOURCE = "/help/manual-test-alumno.canonical.md";

  /** Imágenes del 15.20. */
  private static final int CANONICAL_IMAGES = 9;

  private HelpMarkdownFixture() {
  }

  /** @return el Markdown canónico con la portada reemplazada por la de alumnos */
  static String canonicalMarkdown() {
    String text = resource();
    int firstBreak = text.indexOf('\n');
    return COVER + text.substring(firstBreak);
  }

  /** @return el paquete del manual de prueba con las imágenes img/001.webp a img/009.webp */
  static HelpManualPackage canonicalPackage() {
    Map<String, byte[]> images = new LinkedHashMap<>();
    for (int i = 1; i <= CANONICAL_IMAGES; i++) {
      images.put(String.format("img/%03d.webp", i), webp(i, i));
    }
    return new HelpManualPackage(canonicalMarkdown(), images);
  }

  /**
   * @param body Markdown sin portada
   * @param images imágenes del paquete
   * @return paquete con la portada de alumnos
   */
  static HelpManualPackage packageOf(String body, Map<String, byte[]> images) {
    return new HelpManualPackage(COVER + "\n\n" + body, images);
  }

  /**
   * @param body Markdown sin portada
   * @return paquete con la portada de alumnos y sin imágenes
   */
  static HelpManualPackage packageOf(String body) {
    return packageOf(body, Map.of());
  }

  /**
   * @param width ancho
   * @param height alto
   * @return WebP sin pérdida mínimo con esas dimensiones en la cabecera
   */
  static byte[] webp(int width, int height) {
    byte[] bytes = new byte[32];
    put(bytes, 0, "RIFF");
    bytes[4] = 24;
    put(bytes, 8, "WEBP");
    put(bytes, 12, "VP8L");
    bytes[16] = 12;
    bytes[20] = 0x2f;
    int bits = (width - 1) | ((height - 1) << 14);
    for (int i = 0; i < 4; i++) {
      bytes[21 + i] = (byte) (bits >>> (8 * i));
    }
    return bytes;
  }

  /**
   * @param width ancho
   * @param height alto
   * @return PNG de ese tamaño
   */
  static byte[] png(int width, int height) {
    return encode(width, height, "png");
  }

  /**
   * @param width ancho
   * @param height alto
   * @return JPEG de ese tamaño
   */
  static byte[] jpeg(int width, int height) {
    return encode(width, height, "jpg");
  }

  /**
   * @param entries nombre de entrada y contenido, en orden
   * @return bytes de un ZIP con deflate
   */
  static byte[] zip(Map<String, byte[]> entries) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try (ZipOutputStream zip = new ZipOutputStream(out)) {
      for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
        zip.putNextEntry(new ZipEntry(entry.getKey()));
        zip.write(entry.getValue());
        zip.closeEntry();
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return out.toByteArray();
  }

  /**
   * @param name nombre de la única entrada
   * @param content contenido
   * @return ZIP con esa entrada
   */
  static byte[] zipOf(String name, byte[] content) {
    return zip(Map.of(name, content));
  }

  /**
   * @param markdown contenido de manual.md
   * @return ZIP con solo manual.md
   */
  static byte[] zipOfMarkdown(String markdown) {
    return zipOf("manual.md", markdown.getBytes(StandardCharsets.UTF_8));
  }

  private static byte[] encode(int width, int height, String format) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try {
      ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), format, out);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return out.toByteArray();
  }

  private static void put(byte[] bytes, int at, String text) {
    byte[] ascii = text.getBytes(StandardCharsets.US_ASCII);
    System.arraycopy(ascii, 0, bytes, at, ascii.length);
  }

  private static String resource() {
    try (InputStream in = HelpMarkdownFixture.class.getResourceAsStream(RESOURCE)) {
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
