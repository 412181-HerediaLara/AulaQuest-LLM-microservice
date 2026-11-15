package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.Optional;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;

/**
 * Revisa una imagen del paquete: firma (WebP, PNG o JPEG), tamaño y
 * dimensiones, leyendo solo la cabecera. ImageIO no lee WebP: ahí la
 * cabecera se lee a mano.
 */
public final class HelpImageInspector {

  /** Código: firma que no es WebP, PNG ni JPEG, o cabecera ilegible. */
  public static final String INVALID_FORMAT = "IMAGE_INVALID_FORMAT";

  /** Código: más de 1 MB o más de 2000 × 2000. */
  public static final String TOO_LARGE = "IMAGE_TOO_LARGE";

  /** Tamaño máximo, en bytes. */
  public static final int MAX_BYTES = 1_048_576;

  /** Lado máximo, en píxeles. */
  public static final int MAX_SIDE = 2000;

  /** Tipo de contenido WebP. */
  private static final String WEBP = "image/webp";

  /** Tipo de contenido PNG. */
  private static final String PNG = "image/png";

  /** Tipo de contenido JPEG. */
  private static final String JPEG = "image/jpeg";

  /** Firma PNG. */
  private static final byte[] PNG_SIGNATURE = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};

  /** Cabecera mínima de un WebP para leer sus dimensiones. */
  private static final int WEBP_MIN_LENGTH = 30;

  /** Posición de «WEBP» en el contenedor RIFF. */
  private static final int WEBP_TAG_AT = 8;

  /** Posición del tipo de bloque del WebP. */
  private static final int CHUNK_AT = 12;

  /** Máscara de 14 bits (ancho y alto de VP8 y VP8L). */
  private static final int MASK_14 = 0x3fff;

  /** Bits por dimensión en VP8L. */
  private static final int BITS_14 = 14;

  /** Bits de un byte. */
  private static final int BYTE_BITS = 8;

  /** Máscara de un byte. */
  private static final int BYTE_MASK = 0xff;

  /** Posición de la firma de VP8L. */
  private static final int VP8L_SIGNATURE_AT = 20;

  /** Firma de VP8L. */
  private static final int VP8L_SIGNATURE = 0x2f;

  /** Posición de las dimensiones en VP8L. */
  private static final int VP8L_SIZE_AT = 21;

  /** Posición del código de inicio de VP8. */
  private static final int VP8_START_AT = 23;

  /** Posición del ancho en VP8. */
  private static final int VP8_WIDTH_AT = 26;

  /** Posición del alto en VP8. */
  private static final int VP8_HEIGHT_AT = 28;

  /** Posición del ancho en VP8X. */
  private static final int VP8X_WIDTH_AT = 24;

  /** Posición del alto en VP8X. */
  private static final int VP8X_HEIGHT_AT = 27;

  /** Bytes del código de inicio de VP8. */
  private static final int[] VP8_START = {0x9d, 0x01, 0x2a};

  /** Bytes de una dimensión de 16 bits. */
  private static final int BYTES_16 = 2;

  /** Bytes de una dimensión de 24 bits. */
  private static final int BYTES_24 = 3;

  /** Bytes de las dimensiones de VP8L y de una etiqueta RIFF. */
  private static final int BYTES_32 = 4;

  /** Primer byte de la firma JPEG. */
  private static final int JPEG_FIRST = 0xff;

  /** Segundo byte de la firma JPEG. */
  private static final int JPEG_SECOND = 0xd8;

  /** Largo de la firma JPEG. */
  private static final int JPEG_SIGNATURE_LENGTH = 3;

  /**
   * Por qué una imagen no sirve.
   *
   * @param code código del reporte
   * @param message explicación para el reporte
   */
  public record Problem(String code, String message) {
  }

  /**
   * Resultado de revisar una imagen.
   * @param contentType image/webp, image/png o image/jpeg; null si no se sabe
   * @param width ancho en píxeles (0 si no se pudo leer)
   * @param height alto en píxeles (0 si no se pudo leer)
   * @param sha256 hash en hexadecimal minúscula
   * @param problem por qué no sirve; null si es válida
   */
  public record Inspection(String contentType, int width, int height,
      String sha256, Problem problem) {

    /**
     * @return true si la imagen cumple formato, tamaño y dimensiones
     */
    public boolean valid() {
      return problem == null;
    }

    /**
     * @return código del reporte, o null si es válida
     */
    public String errorCode() {
      return problem == null ? null : problem.code();
    }

    /**
     * @return explicación para el reporte, o null si es válida
     */
    public String errorMessage() {
      return problem == null ? null : problem.message();
    }
  }

  private HelpImageInspector() {
    // Utilitaria sin estado.
  }

  /**
   * @param bytes contenido del archivo
   * @return resultado de la revisión; nunca null
   */
  public static Inspection inspect(byte[] bytes) {
    byte[] content = bytes == null ? new byte[0] : bytes;
    String sha = sha256(content);
    String type = contentType(content);
    if (type == null) {
      return failure(null, 0, 0, sha, INVALID_FORMAT, "La firma del archivo no es WebP, PNG ni JPEG");
    }
    if (content.length > MAX_BYTES) {
      return failure(type, 0, 0, sha, TOO_LARGE, "La imagen pesa más de 1 MB");
    }
    Optional<int[]> size = dimensions(type, content);
    if (size.isEmpty() || size.get()[0] < 1 || size.get()[1] < 1) {
      return failure(type, 0, 0, sha, INVALID_FORMAT, "No se pudo leer el tamaño de la imagen");
    }
    int width = size.get()[0];
    int height = size.get()[1];
    if (width > MAX_SIDE || height > MAX_SIDE) {
      return failure(type, width, height, sha, TOO_LARGE, "La imagen supera 2000 × 2000 píxeles");
    }
    return new Inspection(type, width, height, sha, null);
  }

  private static Inspection failure(String type, int width, int height,
      String sha, String code, String message) {
    return new Inspection(type, width, height, sha,
        new Problem(code, message));
  }

  private static String contentType(byte[] bytes) {
    if (startsWith(bytes, PNG_SIGNATURE)) {
      return PNG;
    }
    if (bytes.length >= JPEG_SIGNATURE_LENGTH && (bytes[0] & BYTE_MASK) == JPEG_FIRST
        && (bytes[1] & BYTE_MASK) == JPEG_SECOND && (bytes[2] & BYTE_MASK) == JPEG_FIRST) {
      return JPEG;
    }
    return isWebp(bytes) ? WEBP : null;
  }

  private static boolean isWebp(byte[] bytes) {
    return bytes.length >= WEBP_TAG_AT + BYTES_32 && "RIFF".equals(ascii(bytes, 0, BYTES_32))
        && "WEBP".equals(ascii(bytes, WEBP_TAG_AT, BYTES_32));
  }

  private static boolean startsWith(byte[] bytes, byte[] prefix) {
    if (bytes.length < prefix.length) {
      return false;
    }
    for (int i = 0; i < prefix.length; i++) {
      if (bytes[i] != prefix[i]) {
        return false;
      }
    }
    return true;
  }

  private static Optional<int[]> dimensions(String type, byte[] bytes) {
    return WEBP.equals(type) ? webpDimensions(bytes) : imageIoDimensions(bytes);
  }

  // ImageIO elige el lector por la cabecera y pide solo el tamaño.
  private static Optional<int[]> imageIoDimensions(byte[] bytes) {
    try (ImageInputStream input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
      Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
      if (!readers.hasNext()) {
        return Optional.empty();
      }
      ImageReader reader = readers.next();
      try {
        reader.setInput(input, true, true);
        return Optional.of(new int[] {reader.getWidth(0), reader.getHeight(0)});
      } finally {
        reader.dispose();
      }
    } catch (IOException | RuntimeException e) {
      return Optional.empty();
    }
  }

  private static Optional<int[]> webpDimensions(byte[] bytes) {
    if (bytes.length < WEBP_MIN_LENGTH) {
      return Optional.empty();
    }
    return switch (ascii(bytes, CHUNK_AT, BYTES_32)) {
      case "VP8 " -> vp8(bytes);
      case "VP8L" -> vp8l(bytes);
      case "VP8X" -> Optional.of(new int[] {
          1 + littleEndian(bytes, VP8X_WIDTH_AT, BYTES_24), 1 + littleEndian(bytes, VP8X_HEIGHT_AT, BYTES_24)});
      default -> Optional.empty();
    };
  }

  private static Optional<int[]> vp8(byte[] bytes) {
    for (int i = 0; i < VP8_START.length; i++) {
      if ((bytes[VP8_START_AT + i] & BYTE_MASK) != VP8_START[i]) {
        return Optional.empty();
      }
    }
    return Optional.of(new int[] {littleEndian(bytes, VP8_WIDTH_AT, BYTES_16) & MASK_14,
        littleEndian(bytes, VP8_HEIGHT_AT, BYTES_16) & MASK_14});
  }

  private static Optional<int[]> vp8l(byte[] bytes) {
    if ((bytes[VP8L_SIGNATURE_AT] & BYTE_MASK) != VP8L_SIGNATURE) {
      return Optional.empty();
    }
    int bits = littleEndian(bytes, VP8L_SIZE_AT, BYTES_32);
    return Optional.of(new int[] {(bits & MASK_14) + 1, ((bits >>> BITS_14) & MASK_14) + 1});
  }

  private static int littleEndian(byte[] bytes, int at, int count) {
    int value = 0;
    for (int i = count - 1; i >= 0; i--) {
      value = (value << BYTE_BITS) | (bytes[at + i] & BYTE_MASK);
    }
    return value;
  }

  private static String ascii(byte[] bytes, int at, int count) {
    return new String(bytes, at, count, StandardCharsets.US_ASCII);
  }

  private static String sha256(byte[] bytes) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 no disponible", e);
    }
  }
}
