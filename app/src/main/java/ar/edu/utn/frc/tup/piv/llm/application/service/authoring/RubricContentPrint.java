package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.application.service.CourseRubricPackService.PackVersion;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAnchor;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricBundle;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricDimensionSpec;
import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Huella del contenido de una rúbrica, sin claves ni orden: criterios por
 * nombre, descripción y peso, y sus niveles por conducta, nota y ejemplo. */
final class RubricContentPrint {
  /** Separador de campos, que no aparece en texto normalizado. */
  private static final String SEP = "\u001f";
  /** Espacios repetidos. */
  private static final Pattern SPACES = Pattern.compile("\\s+");

  private RubricContentPrint() {
  }

  /** Busca una versión ya guardada (no borrador) con el mismo contenido.
   * @param packs versiones activas del curso
   * @param bundle bundle validado
   * @return la primera versión igual, si hay */
  static Optional<PackVersion> sameAs(List<PackVersion> packs, RubricBundle bundle) {
    List<String> wanted = bundle.dimensions().stream().map(RubricContentPrint::line).sorted().toList();
    return packs.stream()
        .filter(p -> !"DRAFT".equals(p.state()) && p.dimensions() != null)
        .filter(p -> wanted.equals(p.dimensions().stream().map(RubricContentPrint::line).sorted().toList()))
        .findFirst();
  }

  /** @param base versión ya guardada
   * @param bundle bundle validado
   * @return si criterios y niveles son los mismos, sin claves ni orden */
  static boolean sameContent(PackVersion base, RubricBundle bundle) {
    return base.dimensions() != null && bundle.dimensions().stream().map(RubricContentPrint::line).sorted().toList()
        .equals(base.dimensions().stream().map(RubricContentPrint::line).sorted().toList());
  }

  private static String line(RubricDimensionSpec d) {
    String base = String.join(SEP, text(d.name()), text(d.description()), weight(d.weight()));
    return Stream.of(d.anchors().low(), d.anchors().medium(), d.anchors().high())
        .map(RubricContentPrint::anchor).reduce(base, (a, b) -> a + SEP + b);
  }

  private static String line(RubricDraftService.DimensionCustomInput d) {
    String base = String.join(SEP, text(d.label()), text(d.criterion()), weight(d.weight()));
    var anchors = d.anchors();
    return Stream.of(anchors == null ? null : anchors.low(), anchors == null ? null : anchors.medium(),
        anchors == null ? null : anchors.high()).map(RubricContentPrint::anchor).reduce(base, (a, b) -> a + SEP + b);
  }

  private static String anchor(RubricAnchor a) {
    return String.join(SEP, text(a.behavior()), Integer.toString(a.referenceScore()), text(a.example()));
  }

  private static String anchor(RubricDraftService.Anchor a) {
    if (a == null) {
      return SEP + SEP;
    }
    return String.join(SEP, text(a.behavior()), String.valueOf(a.referenceScore()), text(a.example()));
  }

  private static String text(String value) {
    return value == null ? "" : SPACES.matcher(value.strip()).replaceAll(" ").toLowerCase(Locale.ROOT);
  }

  private static String weight(BigDecimal value) {
    return value == null ? "" : value.stripTrailingZeros().toPlainString();
  }
}
