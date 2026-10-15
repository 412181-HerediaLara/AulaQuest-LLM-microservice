package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.OcrPort;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import javax.imageio.ImageIO;
import net.sourceforge.tess4j.Tesseract;
import net.sourceforge.tess4j.TesseractException;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** OCR de páginas escaneadas (HU #3989, tarea 3991) y de imágenes publicadas
 * como material (contrato v1.3.0) con Tess4J. Requiere el
 * binario Tesseract en el contenedor; si falta o el OCR está apagado, degrada a
 * "página sin texto" sin abortar la ingesta. */
@Component
public final class Tess4jOcrAdapter implements OcrPort {

  /** Diagnóstico de OCR no disponible. */
  private static final Logger LOG = LoggerFactory.getLogger(Tess4jOcrAdapter.class);
  /** Resolución de renderizado de la página a OCR. */
  private static final int RENDER_DPI = 300;
  /** DPI mínimo al que se degrada una página demasiado grande, para acotar la
   * memoria del render sin volverlo inútil. */
  private static final int MIN_RENDER_DPI = 72;
  /** Puntos por pulgada de la unidad de página PDF (1 pt = 1/72 in). */
  private static final double POINTS_PER_INCH = 72.0;
  /** Rotación de página de un cuarto de vuelta: intercambia ancho y alto. */
  private static final int ROTATION_QUARTER_TURN = 90;
  /** Rotación de página de tres cuartos de vuelta: también intercambia ancho y alto. */
  private static final int ROTATION_THREE_QUARTER_TURN = 270;

  /** Hilos de OCR simultáneos. Tesseract es una llamada nativa que no se puede
   * interrumpir: tras un timeout el hilo sigue hasta que la librería termina, así
   * que el pool limita la cantidad de hilos para que los colgados no se acumulen.
   * La cola no tiene tope: las páginas que no consiguen hilo esperan en ella y,
   * al vencer su presupuesto, se retiran de la cola (ver {@code abandon}). */
  private static final int OCR_MAX_THREADS = 2;

  /** Ejecutor daemon de hilos limitados para el render + OCR por presupuesto (B2). */
  private static final ThreadPoolExecutor OCR_EXECUTOR = newOcrExecutor();

  /** Interruptor del OCR. */
  private final boolean enabled;
  /** Idiomas de Tesseract (p.ej. "spa" o "spa+eng"). */
  private final String language;
  /** Ruta a tessdata, o vacío para la del sistema. */
  private final String dataPath;
  /** Píxeles máximos de una página renderizada; en páginas grandes se baja el
   * DPI en vez de dibujarlas a resolución completa. */
  private final long maxPixels;

  /** @param enabledParam interruptor del OCR
   * @param languageParam idiomas de Tesseract
   * @param dataPathParam ruta a tessdata, o vacío
   * @param maxPixelsParam píxeles máximos por página renderizada */
  public Tess4jOcrAdapter(
      @Value("${llm.rag.ocr.enabled:false}") boolean enabledParam,
      @Value("${llm.rag.ocr.language:spa+eng}") String languageParam,
      @Value("${llm.rag.ocr.data-path:}") String dataPathParam,
      @Value("${llm.rag.ocr.max-pixels:25000000}") long maxPixelsParam) {
    this.enabled = enabledParam;
    this.language = languageParam;
    this.dataPath = dataPathParam;
    this.maxPixels = maxPixelsParam;
  }

  @Override
  public Optional<String> recognize(byte[] pdfBytes, int pageNumber, Duration budget) {
    if (!enabled || pdfBytes == null || pdfBytes.length == 0 || pageNumber < 1) {
      return Optional.empty();
    }
    return withinBudget(
        () -> recognizeNow(pdfBytes, pageNumber), budget, "la página " + pageNumber);
  }

  @Override
  public Optional<String> recognizeImage(byte[] imageBytes, Duration budget) {
    if (!enabled || imageBytes == null || imageBytes.length == 0) {
      return Optional.empty();
    }
    return withinBudget(() -> recognizeImageNow(imageBytes), budget, "la imagen");
  }

  /** Corre el OCR en un hilo aparte para poder cancelarlo si excede el
   * presupuesto restante (B2); sin presupuesto corre en el hilo actual.
   * @param ocr trabajo de render + Tesseract, que ya degrada sus fallos a vacío
   * @param budget presupuesto máximo, o {@code null} sin tope
   * @param target qué se reconoce, para los mensajes
   * @return el texto reconocido, o vacío si vence el presupuesto o falla */
  private static Optional<String> withinBudget(
      Supplier<Optional<String>> ocr, Duration budget, String target) {
    if (budget == null || budget.isZero() || budget.isNegative()) {
      return ocr.get();
    }
    Future<Optional<String>> task = OCR_EXECUTOR.submit(ocr::get);
    try {
      return task.get(budget.toNanos(), TimeUnit.NANOSECONDS);
    } catch (TimeoutException timeout) {
      abandon(task);
      LOG.warn("OCR excedió el presupuesto de {} ms en {}; se omite", budget.toMillis(), target);
      return Optional.empty();
    } catch (InterruptedException interrupted) {
      abandon(task);
      Thread.currentThread().interrupt();
      return Optional.empty();
    } catch (ExecutionException failed) {
      if (failed.getCause() instanceof Error error) {
        rethrowIfFatal(error);
      }
      LOG.warn("OCR falló en {}: {}", target, failed.getMessage());
      return Optional.empty();
    }
  }

  private Optional<String> recognizeImageNow(byte[] imageBytes) {
    try {
      // PNG y JPEG los lee el JDK; WEBP, el lector de TwelveMonkeys registrado por SPI.
      BufferedImage image = ImageIO.read(new ByteArrayInputStream(imageBytes));
      if (image == null) {
        LOG.warn("OCR: no hay lector para la imagen o está dañada; se omite");
        return Optional.empty();
      }
      return ocr(boundedImage(image));
    } catch (Exception | LinkageError notAvailable) {
      LOG.warn("OCR no disponible para la imagen: {}", notAvailable.getMessage());
      return Optional.empty();
    } catch (Error nativeFailure) {
      rethrowIfFatal(nativeFailure);
      LOG.warn("OCR falló por error nativo en la imagen: {}", nativeFailure.getMessage());
      return Optional.empty();
    }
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

  /** @param image imagen a reconocer
   * @return el texto reconocido, o vacío si no hay texto
   * @throws TesseractException si Tesseract falla */
  private Optional<String> ocr(BufferedImage image) throws TesseractException {
    Tesseract tesseract = new Tesseract();
    if (dataPath != null && !dataPath.isBlank()) {
      tesseract.setDatapath(dataPath);
    }
    tesseract.setLanguage(language);
    String text = tesseract.doOCR(image);
    return text == null || text.isBlank() ? Optional.empty() : Optional.of(text);
  }

  private Optional<String> recognizeNow(byte[] pdfBytes, int pageNumber) {
    try (PDDocument document = Loader.loadPDF(pdfBytes)) {
      if (pageNumber > document.getNumberOfPages()) {
        return Optional.empty();
      }
      BufferedImage image = new PDFRenderer(document).renderImageWithDPI(
          pageNumber - 1, effectiveDpi(document.getPage(pageNumber - 1)));
      return ocr(image);
    } catch (Exception | LinkageError notAvailable) {
      // LinkageError cubre la ausencia del binario nativo de Tesseract: el OCR
      // es opcional y la ingesta debe continuar sin él.
      LOG.warn("OCR no disponible en la página {}: {}", pageNumber, notAvailable.getMessage());
      return Optional.empty();
    } catch (Error nativeFailure) {
      // JNA lanza java.lang.Error ("Invalid memory access") cuando tessdata o la
      // librería están a medias; los errores que comprometen la JVM se propagan.
      rethrowIfFatal(nativeFailure);
      LOG.warn(
          "OCR falló por error nativo en la página {}: {}",
          pageNumber,
          nativeFailure.getMessage());
      return Optional.empty();
    }
  }

  private static ThreadPoolExecutor newOcrExecutor() {
    return new ThreadPoolExecutor(
            OCR_MAX_THREADS,
            OCR_MAX_THREADS,
            0L,
            TimeUnit.MILLISECONDS,
            new LinkedBlockingQueue<>(),
            runnable -> {
              Thread thread = new Thread(runnable, "rag-ocr");
              thread.setDaemon(true);
              return thread;
            });
  }

  /** Cancela la página y la saca de la cola si todavía no empezó, para que una
   * página vencida no ocupe lugar ni corra después.
   * @param task tarea de OCR a cancelar */
  private static void abandon(Future<Optional<String>> task) {
    task.cancel(true);
    OCR_EXECUTOR.remove((Runnable) task);
  }

  /** @param failure error capturado durante el OCR
   * @throws VirtualMachineError si el error compromete la JVM */
  private static void rethrowIfFatal(Error failure) {
    if (failure instanceof VirtualMachineError) {
      throw failure;
    }
  }

  /** Calcula el DPI que mantiene el render por debajo de {@link #maxPixels},
   * considerando la rotación de la página.
   * @param page página a renderizar
   * @return DPI acotado a [MIN_RENDER_DPI, RENDER_DPI] */
  int effectiveDpi(PDPage page) {
    PDRectangle box = page.getMediaBox();
    double widthPoints = Math.abs(box.getWidth());
    double heightPoints = Math.abs(box.getHeight());
    int rotation = page.getRotation();
    if (rotation == ROTATION_QUARTER_TURN || rotation == ROTATION_THREE_QUARTER_TURN) {
      double swap = widthPoints;
      widthPoints = heightPoints;
      heightPoints = swap;
    }
    if (widthPoints <= 0 || heightPoints <= 0) {
      return RENDER_DPI;
    }
    // píxeles = (anchoPt * dpi / 72) * (altoPt * dpi / 72)
    double dpiForCap = POINTS_PER_INCH * Math.sqrt(maxPixels / (widthPoints * heightPoints));
    int dpi = (int) Math.floor(Math.min(RENDER_DPI, dpiForCap));
    return Math.max(dpi, MIN_RENDER_DPI);
  }
}
