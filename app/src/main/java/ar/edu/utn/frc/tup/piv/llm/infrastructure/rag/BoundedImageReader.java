package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Iterator;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

/** Decodifica una imagen del material sin superar un tope de píxeles, para
 * acotar la memoria del OCR: submuestrea al leer y, si hace falta, reduce. */
final class BoundedImageReader {

  /** Paso de submuestreo que lee todos los píxeles. */
  private static final int NO_SUBSAMPLING = 1;

  /** Píxeles máximos de la imagen decodificada. */
  private final long maxPixels;

  /** @param maxPixelsParam píxeles máximos de la imagen decodificada */
  BoundedImageReader(long maxPixelsParam) {
    this.maxPixels = maxPixelsParam;
  }

  /** @param imageBytes bytes de la imagen
   * @return la imagen dentro del tope, o {@code null} si no hay lector para ella
   * @throws IOException si la imagen está dañada */
  BufferedImage read(byte[] imageBytes) throws IOException {
    BufferedImage image = readSubsampled(imageBytes);
    return image == null ? null : boundedImage(image);
  }

  /** Lee ancho y alto del encabezado y, sobre {@link #maxPixels}, decodifica 1
   * de cada N píxeles: una imagen enorme y comprimida nunca se abre entera.
   * @param imageBytes PNG o JPEG (JDK), o WEBP (TwelveMonkeys por SPI)
   * @return la imagen decodificada, o {@code null} si no hay lector para ella
   * @throws IOException si la imagen está dañada */
  BufferedImage readSubsampled(byte[] imageBytes) throws IOException {
    try (ImageInputStream input =
        ImageIO.createImageInputStream(new ByteArrayInputStream(imageBytes))) {
      Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
      if (!readers.hasNext()) {
        return null;
      }
      ImageReader reader = readers.next();
      try {
        reader.setInput(input, true, true);
        ImageReadParam param = reader.getDefaultReadParam();
        int step = subsamplingStep((long) reader.getWidth(0) * reader.getHeight(0));
        if (step > NO_SUBSAMPLING) {
          param.setSourceSubsampling(step, step, 0, 0);
        }
        return reader.read(0, param);
      } finally {
        reader.dispose();
      }
    }
  }

  /** @param pixels píxeles de la imagen original
   * @return cada cuántos píxeles tomar uno, por eje, para quedar bajo el tope */
  int subsamplingStep(long pixels) {
    if (pixels <= maxPixels) {
      return NO_SUBSAMPLING;
    }
    return (int) Math.ceil(Math.sqrt((double) pixels / maxPixels));
  }

  /** Achica una imagen que supera {@link #maxPixels}, igual que el render de
   * una página grande, para acotar la memoria de Tesseract.
   * @param image imagen decodificada
   * @return la misma imagen, o una copia reducida proporcionalmente */
  BufferedImage boundedImage(BufferedImage image) {
    long pixels = (long) image.getWidth() * image.getHeight();
    if (pixels <= maxPixels) {
      return image;
    }
    double scale = Math.sqrt((double) maxPixels / pixels);
    int width = Math.max(1, (int) Math.floor(image.getWidth() * scale));
    int height = Math.max(1, (int) Math.floor(image.getHeight() * scale));
    BufferedImage scaled = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
    Graphics2D graphics = scaled.createGraphics();
    try {
      graphics.setRenderingHint(
          RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
      graphics.drawImage(image, 0, 0, width, height, null);
    } finally {
      graphics.dispose();
    }
    return scaled;
  }
}
