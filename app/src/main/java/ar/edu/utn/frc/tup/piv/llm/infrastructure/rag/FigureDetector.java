package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.ImageDetection;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.graphics.PDXObject;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;

/** Recorre un PDF y extrae únicamente las figuras de contenido genuino,
 * descartando encabezados/pies repetidos, íconos diminutos y barras
 * decorativas. */
final class FigureDetector {

  /** Alto mínimo, en píxeles, para que una imagen se considere una figura de
   * contenido. */
  private static final int MIN_IMAGE_HEIGHT_PX = 60;
  /** Relación de aspecto máxima antes de descartar una imagen como barra/línea
   * decorativa. */
  private static final double MAX_DECORATIVE_BAR_RATIO = 3.5;
  /** Formato de imagen utilizado para codificar extracciones. */
  private static final String PNG_FORMAT = "png";

  /** Ancho mínimo, en píxeles, para que una imagen se considere una figura de
   * contenido. */
  private final int minImageWidthPx;

  FigureDetector(int minImageWidthPxParam) {
    this.minImageWidthPx = minImageWidthPxParam;
  }

  /** @param document PDF a inspeccionar
   * @return las figuras de contenido único detectadas en el documento */
  List<ImageDetection> detect(PDDocument document) throws IOException {
    Map<String, Set<Integer>> signaturePages = mapSignatureOccurrences(document);
    return collectUniqueFigures(document, signaturePages);
  }

  private Map<String, Set<Integer>> mapSignatureOccurrences(PDDocument document)
      throws IOException {
    Map<String, Set<Integer>> signaturePages = new HashMap<>();
    for (int pageIdx = 0; pageIdx < document.getNumberOfPages(); pageIdx++) {
      PDResources resources = document.getPage(pageIdx).getResources();
      if (resources == null) {
        continue;
      }
      int pageNum = pageIdx + 1;
      for (COSName name : resources.getXObjectNames()) {
        PDXObject xobj = resources.getXObject(name);
        if (xobj instanceof PDImageXObject img) {
          String sig = PdfImageInspector.computeImageSignature(img);
          addOccurrence(signaturePages, sig, pageNum);
        }
      }
    }
    return signaturePages;
  }

  private static void addOccurrence(
      Map<String, Set<Integer>> signaturePages, String signature, int pageNum) {
    signaturePages.computeIfAbsent(signature, key -> new HashSet<>()).add(pageNum);
  }

  private List<ImageDetection> collectUniqueFigures(
      PDDocument document, Map<String, Set<Integer>> signaturePages) throws IOException {
    List<ImageDetection> detected = new ArrayList<>();
    int imageCounter = 0;
    Set<String> processedInResult = new HashSet<>();
    for (int pageIdx = 0; pageIdx < document.getNumberOfPages(); pageIdx++) {
      PDPage page = document.getPage(pageIdx);
      int pageNumber = pageIdx + 1;
      PDResources resources = page.getResources();
      if (resources == null) {
        continue;
      }
      for (COSName name : resources.getXObjectNames()) {
        PDXObject xobj = resources.getXObject(name);
        boolean eligible =
            xobj instanceof PDImageXObject img
                && isEligibleFigure(img, pageNumber, signaturePages, processedInResult);
        if (!eligible) {
          continue;
        }
        PDImageXObject img = (PDImageXObject) xobj;
        String base64 = PdfImageInspector.convertToBase64(img.getImage());
        String titleHint = PdfImageInspector.findTitleHintOnPage(document, pageNumber);
        detected.add(toImageDetection(imageCounter, pageNumber, img, base64, titleHint));
        imageCounter++;
      }
    }
    return detected;
  }

  private boolean isEligibleFigure(
      PDImageXObject img,
      int pageNumber,
      Map<String, Set<Integer>> signaturePages,
      Set<String> processedInResult) {
    String sig = PdfImageInspector.computeImageSignature(img);
    Set<Integer> pagesAppeared = signaturePages.get(sig);
    if (pagesAppeared != null && pagesAppeared.size() >= 2) {
      return false; // encabezado/pie repetido
    }
    if (img.getWidth() < minImageWidthPx || img.getHeight() < MIN_IMAGE_HEIGHT_PX) {
      return false; // ícono/viñeta diminuta
    }
    double ratioWtoH = (double) img.getWidth() / img.getHeight();
    double ratioHtoW = (double) img.getHeight() / img.getWidth();
    if (ratioWtoH > MAX_DECORATIVE_BAR_RATIO || ratioHtoW > MAX_DECORATIVE_BAR_RATIO) {
      return false; // barra decorativa
    }
    return processedInResult.add(pageNumber + "_" + sig);
  }

  private ImageDetection toImageDetection(
      int imageIndex, int pageNumber, PDImageXObject image, String base64, String titleHint) {
    String format =
        image.getSuffix() == null ? PNG_FORMAT : image.getSuffix().toLowerCase(Locale.ROOT);
    return new ImageDetection(
        imageIndex,
        pageNumber,
        new ImageDetection.Size(image.getWidth(), image.getHeight()),
        format,
        base64,
        titleHint);
  }
}
