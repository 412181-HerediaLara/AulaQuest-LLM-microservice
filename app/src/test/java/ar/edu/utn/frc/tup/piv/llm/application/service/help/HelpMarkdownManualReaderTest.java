package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPdfValidationException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPublishReport;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpStepDetail;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class HelpMarkdownManualReaderTest {

  private static final String FEATURE = "15.20";

  private static final HelpMarkdownManualReader READER = new HelpMarkdownManualReader();

  private static HelpMarkdownManualReader.Result canonical;

  @BeforeAll
  static void readCanonical() {
    canonical = READER.read(HelpMarkdownFixture.canonicalPackage(), HelpAudience.STUDENT);
  }

  // ---- Manual de prueba completo (AC-5, AC-6, AC-11) ----

  @Test
  void canonicalManualPublishes49AndSkips26WithTitleAndLine() {
    HelpPublishReport report = canonical.parsed().report();

    assertThat(canonical.parsed().features()).hasSize(49);
    assertThat(report.publishedFeatures()).isEqualTo(49);
    assertThat(report.skippedFeatures()).isEqualTo(26);
    assertThat(report.imageCount()).isEqualTo(9);
    assertThat(report.warningCount()).isZero();
    assertThat(codes(report, "SKIPPED"))
        .containsEntry("FEATURE_WITHOUT_BLOCKS", 11L).containsEntry("FEATURE_NUMBER_INVALID", 15L);
    assertThat(report.entries()).allSatisfy(entry -> {
      assertThat(entry.featureTitle()).isNotBlank();
      assertThat(entry.line()).isPositive();
      assertThat(entry.message()).isNotBlank();
    });
    assertThat(report.entries().stream().filter(e -> "FEATURE_WITHOUT_BLOCKS".equals(e.code())))
        .allSatisfy(entry -> assertThat(entry.featureNumber()).matches("1\\.\\d+"));
  }

  @Test
  void feature1520HasFullTitleAndSevenCleanSteps() {
    HelpParsedFeature feature = feature(FEATURE);

    assertThat(feature.featureTitle())
        .isEqualTo("Ajustar la apariencia de la plataforma: estilo, tema, idioma y accesibilidad");
    assertThat(feature.pageNumber()).isZero();
    assertThat(feature.groupNumber()).isEqualTo(15);
    assertThat(feature.groupTitle()).isEqualTo("Tu cuenta: registro, inicio de sesión, seguridad y perfil");
    assertThat(feature.blocks()).containsKeys(HelpBlockType.values());
    String procedure = feature.blocks().get(HelpBlockType.PROCEDIMIENTO);
    assertThat(procedure.lines()).hasSize(7);
    assertThat(procedure).startsWith("1. En «Estilo de experiencia», elegí «Arcade» o «Sobrio».\n2. ");
    assertThat(procedure).contains("\n7. Tocá «Guardar». Para volver al color del tema, tocá «Restablecer».");
    assertThat(feature.blocks().get(HelpBlockType.LOGICA)).startsWith("Propósito y Concepto: Podés adaptar");
    assertThat(feature.blocks().get(HelpBlockType.UBICACION)).startsWith("Ruta de Navegación Exacta: Menú de tu cuenta");
  }

  @Test
  void feature1520StepDetailsPointAtTheRightSteps() {
    List<HelpStepDetail> location = details(FEATURE, HelpBlockType.UBICACION);
    List<HelpStepDetail> procedure = details(FEATURE, HelpBlockType.PROCEDIMIENTO);

    assertThat(location).extracting(HelpStepDetail::stepIndex).containsExactly(0, 1);
    assertThat(procedure).extracting(HelpStepDetail::stepIndex).containsExactly(0, 1, 2, 3, 4, 5, 6);
    assertThat(procedure.get(3).image().zones()).hasSize(2);
    assertThat(procedure.get(4).image().zones()).hasSize(2);
    assertThat(procedure.get(0).image().zones()).hasSize(1);
    assertThat(procedure.get(0).image().altText()).isEqualTo("Opciones Arcade y Sobrio resaltadas");
    assertThat(procedure.get(0).image().zones().get(0).x()).isEqualTo(20.5);
    assertThat(procedure.get(0).image().width()).isEqualTo(3);
    assertThat(location.get(0).richText()).isNull();
    assertThat(canonical.images()).hasSize(9);
  }

  @Test
  void noPublishedTextHasMarkersBulletsOrDoubleNumbers() {
    assertThat(canonical.parsed().features()).allSatisfy(feature ->
        assertThat(feature.blocks().values()).allSatisfy(text -> {
          assertThat(text).doesNotContain("**").doesNotContain("●");
          assertThat(text).doesNotContain("1. 1.");
        }));
    assertThat(canonical.parsed().stepDetails()).allSatisfy(detail -> {
      if (detail.richText() != null) {
        assertThat(detail.richText()).doesNotContain("●");
      }
    });
  }

  @Test
  void textGoesThroughTheSameBlockItemsAsThePdf() {
    HelpParsedFeature feature = feature(FEATURE);

    List<HelpItem> logic = HelpBlockItems.parse(HelpBlockType.LOGICA, feature.blocks().get(HelpBlockType.LOGICA));
    List<HelpItem> errors = HelpBlockItems.parse(HelpBlockType.ERRORES, feature.blocks().get(HelpBlockType.ERRORES));

    assertThat(logic).extracting(HelpItem::label)
        .containsExactly("Propósito y Concepto", "Condiciones Previas", "Reglas y Límites Operativos",
            "Fórmulas o Criterios de Cálculo");
    assertThat(logic.get(2).children()).hasSize(3);
    assertThat(errors.get(0).label()).isEqualTo("Resolución de Errores Frecuentes");
    assertThat(errors.get(0).children().get(0).label())
        .isEqualTo("El código tiene que tener 6 caracteres hexadecimales (0-9, A-F).");
  }

  // ---- Portada ----

  @Test
  void coverWithTheOtherPhraseIsAccepted() {
    HelpManualPackage pkg = new HelpManualPackage("MANUAL DE USO DE PLATAFORMA PARA ESTUDIANTES\n\n" + minimal(), Map.of());

    assertThat(READER.read(pkg, HelpAudience.STUDENT).parsed().features()).hasSize(1);
  }

  @Test
  void coverWithoutAudienceIsRejected() {
    HelpManualPackage pkg = new HelpManualPackage("Un manual cualquiera\n\n" + minimal(), Map.of());

    assertThatThrownBy(() -> READER.read(pkg, HelpAudience.STUDENT))
        .isInstanceOf(HelpPdfValidationException.class).hasMessageContaining("portada");
  }

  @Test
  void coverWithTwoAudiencesIsRejected() {
    HelpManualPackage pkg = new HelpManualPackage(
        "MANUAL DE AYUDA PARA ESTUDIANTES y MANUAL DE AYUDA PARA DOCENTES\n\n" + minimal(), Map.of());

    assertThatThrownBy(() -> READER.read(pkg, HelpAudience.STUDENT)).isInstanceOf(HelpPdfValidationException.class);
  }

  @Test
  void coverThatDoesNotMatchTheChosenAudienceIsRejected() {
    assertThatThrownBy(() -> READER.read(HelpMarkdownFixture.packageOf(minimal()), HelpAudience.PROFESSOR))
        .isInstanceOf(HelpPdfValidationException.class).hasMessageContaining("STUDENT");
  }

  @Test
  void manualWithoutAnyValidFeatureIsRejected() {
    String body = "# 1. Área\n\n## Sin número\n\n### 1. Lógica\n\n- **Propósito y Concepto:** x\n";

    assertThatThrownBy(() -> READER.read(HelpMarkdownFixture.packageOf(body), HelpAudience.STUDENT))
        .isInstanceOf(HelpPdfValidationException.class).hasMessageContaining("ninguna funcionalidad válida");
  }

  // ---- Funcionalidades omitidas (data-model 3.2) ----

  @Test
  void subLevelNumberIsInvalid() {
    String body = minimal() + "\n## 4.4.1 Subnivel\n\n### 1. Lógica\n\n- **Propósito y Concepto:** x\n";

    HelpPublishReport report = read(body).parsed().report();

    assertThat(report.entries()).singleElement().satisfies(entry -> {
      assertThat(entry.code()).isEqualTo("FEATURE_NUMBER_INVALID");
      assertThat(entry.severity()).isEqualTo("SKIPPED");
      assertThat(entry.featureNumber()).isNull();
      assertThat(entry.featureTitle()).isEqualTo("4.4.1 Subnivel");
    });
  }

  @Test
  void repeatedNumberKeepsTheFirst() {
    String body = minimal() + "\n## 1.1 Otro título\n\n### 1. Lógica\n\n- **Propósito y Concepto:** y\n";

    HelpMarkdownManualReader.Result result = read(body);

    assertThat(result.parsed().features()).extracting(HelpParsedFeature::featureTitle).containsExactly("Primera");
    assertThat(result.parsed().report().entries()).singleElement().satisfies(entry -> {
      assertThat(entry.code()).isEqualTo("FEATURE_NUMBER_DUPLICATED");
      assertThat(entry.featureNumber()).isEqualTo("1.1");
      assertThat(entry.line()).isPositive();
    });
  }

  @Test
  void repeatedTitleKeepsTheFirst() {
    String body = minimal() + "\n## 1.2 Primera\n\n### 1. Lógica\n\n- **Propósito y Concepto:** y\n";

    HelpPublishReport report = read(body).parsed().report();

    assertThat(report.publishedFeatures()).isEqualTo(1);
    assertThat(report.entries()).singleElement().extracting(HelpPublishReport.Entry::code)
        .isEqualTo("FEATURE_TITLE_DUPLICATED");
  }

  @Test
  void skippedFeatureLosesItsImagesAndWarnings() {
    String body = minimal() + "\n## 1.1 Repetida\n\n### 3. Procedimiento\n\n1. Paso\n   ![](img/001.webp)\n";

    HelpMarkdownManualReader.Result result = read(body, Map.of("img/001.webp", HelpMarkdownFixture.webp(1, 1)));

    assertThat(result.parsed().stepDetails()).isEmpty();
    assertThat(result.images()).isEmpty();
    assertThat(codes(result.parsed().report(), "WARNING")).isEmpty();
  }

  // ---- Avisos (data-model 3.3) ----

  @Test
  void missingImageLeavesTheStepWithoutIt() {
    HelpMarkdownManualReader.Result result = read(procedure("1. Paso uno\n   ![Pantalla](img/001.webp)\n"));

    assertThat(result.parsed().stepDetails()).isEmpty();
    assertWarning(result, "IMAGE_MISSING");
    assertThat(result.parsed().features().get(0).blocks().get(HelpBlockType.PROCEDIMIENTO)).isEqualTo("1. Paso uno");
  }

  @Test
  void imageWithoutAltIsDropped() {
    HelpMarkdownManualReader.Result result = read(procedure("1. Paso uno\n   ![](img/001.webp)\n"),
        Map.of("img/001.webp", HelpMarkdownFixture.webp(1, 1)));

    assertThat(result.parsed().stepDetails()).isEmpty();
    assertWarning(result, "IMAGE_WITHOUT_ALT");
  }

  @Test
  void imageWithWrongSignatureIsDropped() {
    HelpMarkdownManualReader.Result result = read(procedure("1. Paso uno\n   ![Pantalla](img/001.webp)\n"),
        Map.of("img/001.webp", "no soy una imagen".getBytes(StandardCharsets.UTF_8)));

    assertThat(result.parsed().stepDetails()).isEmpty();
    assertWarning(result, "IMAGE_INVALID_FORMAT");
  }

  @Test
  void imageTooBigIsDropped() {
    HelpMarkdownManualReader.Result result = read(procedure("1. Paso uno\n   ![Pantalla](img/001.png)\n"),
        Map.of("img/001.png", HelpMarkdownFixture.png(2001, 1)));

    assertThat(result.parsed().stepDetails()).isEmpty();
    assertWarning(result, "IMAGE_TOO_LARGE");
  }

  @Test
  void invalidZoneKeepsTheImageWithoutZones() {
    HelpMarkdownManualReader.Result result = read(
        procedure("1. Paso uno\n   ![Pantalla](img/001.webp \"zona: 90 90 20 20\")\n"),
        Map.of("img/001.webp", HelpMarkdownFixture.webp(10, 20)));

    assertThat(result.parsed().stepDetails()).singleElement().satisfies(detail -> {
      assertThat(detail.image().zones()).isEmpty();
      assertThat(detail.image().width()).isEqualTo(10);
      assertThat(detail.image().height()).isEqualTo(20);
    });
    assertWarning(result, "IMAGE_ZONE_INVALID");
  }

  @Test
  void secondImageInAStepIsExtra() {
    HelpMarkdownManualReader.Result result = read(
        procedure("1. Paso uno\n   ![Una](img/001.webp)\n   ![Dos](img/002.webp)\n"),
        Map.of("img/001.webp", HelpMarkdownFixture.webp(1, 1), "img/002.webp", HelpMarkdownFixture.webp(2, 2)));

    assertThat(result.parsed().stepDetails()).singleElement()
        .satisfies(detail -> assertThat(detail.image().altText()).isEqualTo("Una"));
    assertWarning(result, "IMAGE_EXTRA");
  }

  @Test
  void imageOutsideLocationAndStepsIsIgnored() {
    String body = "## 1.1 Primera\n\n### 1. Lógica\n\n- **Propósito y Concepto:** x\n\n![Suelta](img/001.webp)\n";

    HelpMarkdownManualReader.Result result = read(body, Map.of("img/001.webp", HelpMarkdownFixture.webp(1, 1)));

    assertThat(result.parsed().stepDetails()).isEmpty();
    assertThat(result.images()).isEmpty();
    assertWarning(result, "IMAGE_OUTSIDE_STEP");
  }

  @Test
  void imageAloneInLocationHasNoStepToJoin() {
    String body = "## 1.1 Primera\n\n### 2. Ubicación\n\n- **Ruta de Navegación Exacta:** Menú\n\n"
        + "![Suelta](img/001.webp)\n";

    HelpMarkdownManualReader.Result result = read(body, Map.of("img/001.webp", HelpMarkdownFixture.webp(1, 1)));

    assertThat(result.parsed().stepDetails()).isEmpty();
    assertWarning(result, "IMAGE_OUTSIDE_STEP");
  }

  @Test
  void imageThatDoesNotMatchAnyStepIsReportedOutside() {
    String body = "## 1.1 Primera\n\n### 2. Ubicación\n\n- **Ruta de Navegación Exacta:** Menú\n"
        + "  ![En la ruta](img/001.webp)\n";

    HelpMarkdownManualReader.Result result = read(body, Map.of("img/001.webp", HelpMarkdownFixture.webp(1, 1)));

    assertThat(result.parsed().stepDetails()).isEmpty();
    assertWarning(result, "IMAGE_OUTSIDE_STEP");
  }

  @Test
  void unusedImageIsReportedAndNotStored() {
    HelpMarkdownManualReader.Result result = read(minimal(), Map.of("img/009.webp", HelpMarkdownFixture.webp(1, 1)));

    assertThat(result.images()).isEmpty();
    assertThat(result.parsed().report().entries()).singleElement().satisfies(entry -> {
      assertThat(entry.code()).isEqualTo("IMAGE_UNUSED");
      assertThat(entry.message()).contains("img/009.webp");
      assertThat(entry.featureNumber()).isNull();
    });
  }

  @Test
  void invalidRouteIsReportedAndValidRouteIsKept() {
    String body = "## 1.1 Primera\n\nRuta: https://malo.example/x\n\n### 1. Lógica\n\n- **Propósito y Concepto:** x\n\n"
        + "## 1.2 Segunda\n\nRuta: /student/profile\n\n### 1. Lógica\n\n- **Propósito y Concepto:** y\n";

    HelpMarkdownManualReader.Result result = read(body);

    assertThat(result.parsed().features()).extracting(HelpParsedFeature::route).containsExactly(null, "/student/profile");
    assertWarning(result, "ROUTE_INVALID");
  }

  // ---- Detalles de paso ----

  @Test
  void boldStepKeepsRichTextAndPlainTextDropsTheMarks() {
    HelpMarkdownManualReader.Result result = read(procedure("1. Tocá **Guardar** para seguir.\n2. Sin negrita.\n"));

    assertThat(result.parsed().features().get(0).blocks().get(HelpBlockType.PROCEDIMIENTO))
        .isEqualTo("1. Tocá Guardar para seguir.\n2. Sin negrita.");
    assertThat(result.parsed().stepDetails()).singleElement().satisfies(detail -> {
      assertThat(detail.richText()).isEqualTo("Tocá **Guardar** para seguir.");
      assertThat(detail.stepIndex()).isZero();
      assertThat(detail.image()).isNull();
    });
  }

  @Test
  void emphasisInsideBoldIsPlainText() {
    HelpMarkdownManualReader.Result result = read(procedure("1. Tocá **_Guardar_** ya.\n"));

    assertThat(result.parsed().stepDetails()).singleElement()
        .satisfies(detail -> assertThat(detail.richText()).isEqualTo("Tocá **Guardar** ya."));
  }

  @Test
  void literalAsterisksInARowCollapseToOne() {
    HelpMarkdownManualReader.Result result = read(procedure("1. Campo \\*\\*obligatorio\\*\\* y **más**\n"));

    assertThat(result.parsed().features().get(0).blocks().get(HelpBlockType.PROCEDIMIENTO))
        .isEqualTo("1. Campo *obligatorio* y más");
    assertThat(result.parsed().stepDetails().get(0).richText()).isEqualTo("Campo *obligatorio* y **más**");
  }

  @Test
  void stepsAreNumberedStraightThroughSubheadingsAndKeepSubItems() {
    String body = procedure("Primera parte\n\n1. Uno\n   ![A](img/001.webp)\n   - sub uno\n   - sub dos\n\n"
        + "Segunda parte\n\n2. Dos\n   ![B](img/002.webp)\n");

    HelpMarkdownManualReader.Result result = read(body,
        Map.of("img/001.webp", HelpMarkdownFixture.webp(1, 1), "img/002.webp", HelpMarkdownFixture.webp(3, 3)));

    String text = result.parsed().features().get(0).blocks().get(HelpBlockType.PROCEDIMIENTO);
    assertThat(text).isEqualTo("Primera parte\n1. Uno\n   - sub uno\n   - sub dos\nSegunda parte\n2. Dos");
    assertThat(result.parsed().stepDetails()).extracting(HelpStepDetail::stepIndex).containsExactly(0, 1);
  }

  @Test
  void sameImageUsedTwiceIsStoredOnce() {
    String body = procedure("1. Uno\n   ![A](img/001.webp)\n2. Dos\n   ![B](img/002.webp)\n");
    byte[] same = HelpMarkdownFixture.webp(5, 5);

    HelpMarkdownManualReader.Result result = read(body, Map.of("img/001.webp", same, "img/002.webp", same.clone()));

    assertThat(result.images()).hasSize(1);
    assertThat(result.parsed().report().imageCount()).isEqualTo(1);
    assertThat(result.parsed().stepDetails()).extracting(detail -> detail.image().imageId())
        .containsOnly(result.images().get(0).imageId());
  }

  @Test
  void unknownBlockHeadingsAndIntroductionAreIgnored() {
    String body = "Introducción del área\n\n## 1.1 Primera\n\nPárrafo suelto\n\n### 9. Otro apartado\n\n- algo\n\n"
        + "### 1. Lógica\n\n- **Propósito y Concepto:** x\n\n#### Subtítulo hondo\n";

    HelpParsedFeature feature = read(body).parsed().features().get(0);

    assertThat(feature.blocks()).containsOnlyKeys(HelpBlockType.LOGICA);
    assertThat(feature.blocks().get(HelpBlockType.LOGICA)).isEqualTo("Propósito y Concepto: x");
  }

  @Test
  void locationParagraphsAreStepsEvenWithBoldText() {
    String body = "## 1.1 Primera\n\n### 2. Ubicación\n\n- **Ruta de Navegación Exacta:** Menú › Perfil\n\n"
        + "Abrí **Mi perfil**.\n![Menú](img/001.webp \"zona: 1 2 3 4\")\n\nLuego seguí.\n";

    HelpMarkdownManualReader.Result result = read(body, Map.of("img/001.webp", HelpMarkdownFixture.webp(1, 1)));

    assertThat(result.parsed().stepDetails()).singleElement().satisfies(detail -> {
      assertThat(detail.blockType()).isEqualTo(HelpBlockType.UBICACION);
      assertThat(detail.stepIndex()).isZero();
      assertThat(detail.richText()).isEqualTo("Abrí **Mi perfil**.");
      assertThat(detail.image().zones()).hasSize(1);
    });
    assertThat(result.parsed().features().get(0).blocks().get(HelpBlockType.UBICACION))
        .isEqualTo("Ruta de Navegación Exacta: Menú › Perfil\nAbrí Mi perfil.\nLuego seguí.");
  }

  @Test
  void aRepeatedNumberKeepsTheOccurrenceWithMoreSections() {
    String body = "# 1. Área\n\n## 1.1 Incompleta\n\n### 5. Errores\n\n- **Reversibilidad:** no\n\n"
        + "## 1.1 Completa\n\n### 1. Lógica\n\n- **Propósito y Concepto:** x\n\n"
        + "### 3. Procedimiento\n\n1. Tocá «Guardar».\n";

    HelpMarkdownManualReader.Result result = read(body);

    assertThat(result.parsed().features()).extracting(HelpParsedFeature::featureTitle).containsExactly("Completa");
    assertThat(result.parsed().report().entries()).singleElement().satisfies(entry -> {
      assertThat(entry.code()).isEqualTo("FEATURE_NUMBER_DUPLICATED");
      assertThat(entry.featureTitle()).isEqualTo("Incompleta");
      assertThat(entry.line()).isPositive();
      assertThat(entry.message()).contains("de la línea", "más apartados").doesNotContain("página");
    });
  }

  @Test
  void anEmptyHeadingOfAPublishedNumberIsAMentionAndIsNotReported() {
    String body = "# 1. Área\n\n## 1.1 Primera\n\n" + minimal();

    HelpMarkdownManualReader.Result result = read(body);

    assertThat(result.parsed().features()).hasSize(1);
    assertThat(result.parsed().report().entries()).isEmpty();
  }

  @Test
  void theCoverIsEverythingBeforeTheFirstNumberedAreaOrFeature() {
    String withLogo = "![logo](img/logo.png)\n\nPlataforma de aprendizaje\n\n"
        + "# MANUAL DE USO DE PLATAFORMA PARA ESTUDIANTES\n\n" + minimal();

    HelpMarkdownManualReader.Result result =
        READER.read(new HelpManualPackage(withLogo, Map.of()), HelpAudience.STUDENT);

    assertThat(result.parsed().features()).hasSize(1);
    assertThat(HelpMarkdownManualReader.coverAudience(
        "MANUAL DE USO DE PLATAFORMA PARA DOCENTES\n\n# 1. Área\n\nVer el manual de ayuda para estudiantes"))
        .contains(HelpAudience.PROFESSOR);
  }

  @Test
  void aTitleAfterTheFirstAreaIsNotTheCover() {
    String late = "# 1. Área\n\nMANUAL DE AYUDA PARA ESTUDIANTES\n\n## 1.1 Primera\n\n### 1. Lógica\n\n- x\n";

    assertThatThrownBy(() -> READER.read(new HelpManualPackage(late, Map.of()), HelpAudience.STUDENT))
        .isInstanceOf(HelpPdfValidationException.class)
        .hasMessage(HelpManualRules.COVER_MESSAGE);
  }

  @Test
  void coverAudienceReadsTheFirstNonBlankLine() {
    assertThat(HelpMarkdownManualReader.coverAudience("\n\nMANUAL DE AYUDA PARA DOCENTES\n"))
        .contains(HelpAudience.PROFESSOR);
    assertThat(HelpMarkdownManualReader.coverAudience(null)).isEmpty();
    assertThat(HelpMarkdownManualReader.coverAudience("")).isEmpty();
  }

  @Test
  void reportKeepsAtMost300EntriesButCountsEveryWarning() {
    Map<String, byte[]> unused = IntStream.rangeClosed(1, 301).boxed()
        .collect(Collectors.toMap(i -> "img/u" + i + ".webp", i -> HelpMarkdownFixture.webp(1, 1)));

    HelpPublishReport report = read(minimal(), unused).parsed().report();

    assertThat(report.entries()).hasSize(300);
    assertThat(report.warningCount()).isEqualTo(301);
    assertThat(report.publishedFeatures()).isEqualTo(1);
  }

  // ---- Utilidades ----

  private static String minimal() {
    return "# 1. Área\n\n## 1.1 Primera\n\n### 1. Lógica\n\n- **Propósito y Concepto:** x\n";
  }

  private static String procedure(String steps) {
    return "## 1.1 Primera\n\n### 3. Procedimiento\n\n" + steps;
  }

  private static HelpMarkdownManualReader.Result read(String body) {
    return read(body, Map.of());
  }

  private static HelpMarkdownManualReader.Result read(String body, Map<String, byte[]> images) {
    return READER.read(HelpMarkdownFixture.packageOf(body, images), HelpAudience.STUDENT);
  }

  private static HelpParsedFeature feature(String number) {
    return canonical.parsed().features().stream().filter(f -> number.equals(f.featureNumber())).findFirst()
        .orElseThrow();
  }

  private static List<HelpStepDetail> details(String number, HelpBlockType type) {
    return canonical.parsed().stepDetails().stream()
        .filter(d -> number.equals(d.featureNumber()) && d.blockType() == type).toList();
  }

  private static Map<String, Long> codes(HelpPublishReport report, String severity) {
    return report.entries().stream().filter(entry -> severity.equals(entry.severity()))
        .collect(Collectors.groupingBy(HelpPublishReport.Entry::code, Collectors.counting()));
  }

  private static void assertWarning(HelpMarkdownManualReader.Result result, String code) {
    HelpPublishReport report = result.parsed().report();
    assertThat(report.entries()).filteredOn(entry -> code.equals(entry.code())).singleElement().satisfies(entry -> {
      assertThat(entry.severity()).isEqualTo("WARNING");
      assertThat(entry.featureNumber()).isEqualTo("1.1");
      assertThat(entry.line()).isPositive();
    });
    assertThat(report.warningCount()).isEqualTo((int) report.entries().stream()
        .filter(entry -> "WARNING".equals(entry.severity())).count());
    assertThat(report.skippedFeatures()).isZero();
  }
}
