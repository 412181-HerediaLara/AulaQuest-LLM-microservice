package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpStepImagePort;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpImageContent;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPublishReport;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpStepDetail;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Camino Markdown de la ingesta: abre el ZIP, lo lee y guarda sus imágenes. */
@Component
public class HelpMarkdownIngestion {

  /** Firma local de un ZIP: "PK" seguido de 3 y 4. */
  private static final byte[] ZIP_SIGNATURE = {'P', 'K', 3, 4};

  /** Firma de un ZIP vacío: "PK" seguido de 5 y 6. */
  private static final byte[] EMPTY_ZIP_SIGNATURE = {'P', 'K', 5, 6};

  /** Abre el paquete ZIP del manual. */
  private final HelpManualPackageReader packageReader;

  /** Lee el Markdown canónico. */
  private final HelpMarkdownManualReader markdownReader;

  /** Guarda imágenes y detalles de paso. */
  private final HelpStepImagePort stepImagePort;

  /**
   * @param packageReaderParam lector del paquete ZIP
   * @param markdownReaderParam lector del Markdown
   * @param stepImagePortParam persistencia de imágenes y detalles de paso
   */
  public HelpMarkdownIngestion(
      HelpManualPackageReader packageReaderParam,
      HelpMarkdownManualReader markdownReaderParam,
      HelpStepImagePort stepImagePortParam) {
    this.packageReader = packageReaderParam;
    this.markdownReader = markdownReaderParam;
    this.stepImagePort = stepImagePortParam;
  }

  /**
   * @param bytes contenido recibido
   * @return true si empieza con la firma de un ZIP, aunque esté vacío
   */
  public static boolean isZip(byte... bytes) {
    return startsWith(bytes, ZIP_SIGNATURE) || startsWith(bytes, EMPTY_ZIP_SIGNATURE);
  }

  private static boolean startsWith(byte[] bytes, byte[] signature) {
    return bytes != null && bytes.length >= signature.length
        && Arrays.equals(bytes, 0, signature.length, signature, 0, signature.length);
  }

  /**
   * Abre y valida el paquete: no persiste nada.
   * @param zip bytes del ZIP
   * @param audience audiencia elegida
   * @return lo leído del paquete
   */
  public Prepared prepare(byte[] zip, HelpAudience audience) {
    HelpManualPackage pkg = packageReader.read(zip);
    HelpMarkdownManualReader.Result result = markdownReader.read(pkg, audience);
    return new Prepared(pkg.markdown(), result.parsed().features(), result.parsed().report(),
        result.images(), result.parsed().stepDetails());
  }

  /**
   * Guarda las imágenes y los detalles de paso del manual ya registrado.
   * @param manualId manual dueño
   * @param prepared lo leído del paquete
   */
  public void storeImages(UUID manualId, Prepared prepared) {
    stepImagePort.saveAll(manualId, prepared.images(), prepared.stepDetails());
  }

  /**
   * Lo leído de un paquete Markdown.
   * @param markdown texto canónico del manual
   * @param features guías parseadas
   * @param report reporte de publicación
   * @param images contenido de las imágenes
   * @param stepDetails detalles de paso
   */
  public record Prepared(String markdown, List<HelpParsedFeature> features, HelpPublishReport report,
      List<HelpImageContent> images, List<HelpStepDetail> stepDetails) { }
}
