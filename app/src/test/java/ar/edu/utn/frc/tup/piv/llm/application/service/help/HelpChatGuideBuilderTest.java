package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpFeatureRoutePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpStepImagePort;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpSectionRef;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpStepDetail;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpStepImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class HelpChatGuideBuilderTest {

  static final UUID MANUAL_ID = UUID.randomUUID();
  static final String FEATURE = "15.20";
  static final String TITLE = "Ajustar la apariencia de la plataforma: estilo, tema, idioma y accesibilidad";

  private static HelpMarkdownManualReader.Result canonical;

  private HelpStepImagePort images;
  private HelpFeatureRoutePort routes;
  private HelpChatGuideBuilder builder;

  @BeforeAll
  static void readCanonical() {
    canonical = new HelpMarkdownManualReader().read(HelpMarkdownFixture.canonicalPackage(), HelpAudience.STUDENT);
  }

  @BeforeEach
  void setUp() {
    images = mock(HelpStepImagePort.class);
    routes = mock(HelpFeatureRoutePort.class);
    builder = new HelpChatGuideBuilder(images, routes);
    when(images.findByFeature(MANUAL_ID, FEATURE)).thenReturn(detailsOf(canonical, FEATURE));
    when(routes.findByTitleKey(HelpAudience.STUDENT, ar.edu.utn.frc.tup.piv.llm.domain.help.HelpTitleKey.of(TITLE)))
        .thenReturn(Optional.of("/profile"));
  }

  // Los fragmentos de una funcionalidad tal como los dejó el lector del manual.
  static List<HelpManualChunk> chunksOf(HelpMarkdownManualReader.Result result, String number) {
    HelpParsedFeature feature = result.parsed().features().stream()
        .filter(f -> f.featureNumber().equals(number)).findFirst().orElseThrow();
    List<HelpManualChunk> chunks = new ArrayList<>();
    int index = 0;
    for (Map.Entry<HelpBlockType, String> block : feature.blocks().entrySet()) {
      chunks.add(new HelpManualChunk(UUID.randomUUID(), MANUAL_ID, 1, index++, block.getValue(),
          new HelpSectionRef(feature.groupNumber(), feature.groupTitle(), number, feature.featureTitle(),
              block.getKey()), null));
    }
    return chunks;
  }

  static List<HelpStepDetail> detailsOf(HelpMarkdownManualReader.Result result, String number) {
    return result.parsed().stepDetails().stream().filter(d -> d.featureNumber().equals(number)).toList();
  }

  static HelpMarkdownManualReader.Result readBody(String body, int imageCount) {
    Map<String, byte[]> files = new java.util.LinkedHashMap<>();
    for (int i = 1; i <= imageCount; i++) {
      files.put(String.format("img/%03d.webp", i), HelpMarkdownFixture.webp(i + 10, i + 10));
    }
    return new HelpMarkdownManualReader().read(HelpMarkdownFixture.packageOf(body, files), HelpAudience.STUDENT);
  }

  @Test
  void feature1520HasNineStepsInOrderWithImagesAndZones() {
    HelpChatGuide guide = builder.build(HelpAudience.STUDENT, chunksOf(canonical, FEATURE)).orElseThrow();

    assertThat(guide.featureNumber()).isEqualTo(FEATURE);
    assertThat(guide.title()).isEqualTo(TITLE);
    assertThat(guide.stepCount()).isEqualTo(7);
    assertThat(guide.steps()).hasSize(9);
    assertThat(guide.steps().stream().map(HelpChatGuide.Step::kind))
        .containsExactly("LOCATION", "LOCATION", "STEP", "STEP", "STEP", "STEP", "STEP", "STEP", "STEP");
    assertThat(guide.steps().stream().map(HelpChatGuide.Step::number)).containsExactly(1, 2, 1, 2, 3, 4, 5, 6, 7);
    assertThat(guide.steps()).allSatisfy(step -> {
      HelpStepImage image = step.image();
      assertThat(image).isNotNull();
      assertThat(image.imageId()).isNotNull();
      assertThat(image.altText()).isNotBlank();
      assertThat(image.width()).isPositive();
      assertThat(image.height()).isPositive();
      assertThat(image.zones()).isNotEmpty();
    });
    // Pasos 4 y 5 del procedimiento: dos zonas cada uno.
    assertThat(guide.steps().get(5).image().zones()).hasSize(2);
    assertThat(guide.steps().get(6).image().zones()).hasSize(2);
    assertThat(guide.steps().get(2).text()).isEqualTo("En «Estilo de experiencia», elegí «Arcade» o «Sobrio».");
    assertThat(guide.steps().get(0).text()).isEqualTo("Abrí el menú de tu cuenta (arriba a la derecha) y tocá «Mi perfil».");
    assertThat(guide.steps().get(2).details()).isNull();
  }

  @Test
  void locationIsTheRouteCutAtTheFirstSentenceAndTheRestIsTheNote() {
    HelpChatGuide guide = builder.build(HelpAudience.STUDENT, chunksOf(canonical, FEATURE)).orElseThrow();

    assertThat(guide.location()).containsExactly("Menú de tu cuenta", "«Mi perfil»", "pestaña «Apariencia y color»");
    assertThat(guide.note())
        .isEqualTo("El menú de tu cuenta también permite cambiar el estilo, el tema y el idioma.");
  }

  @Test
  void routeAndPurposeComeFromTheirSources() {
    HelpChatGuide guide = builder.build(HelpAudience.STUDENT, chunksOf(canonical, FEATURE)).orElseThrow();

    assertThat(guide.route()).isEqualTo("/profile");
    assertThat(guide.purpose()).startsWith("Podés adaptar cómo se ve la plataforma");
  }

  @Test
  void withoutAStoredRouteTheFieldIsAbsent() {
    when(routes.findByTitleKey(HelpAudience.STUDENT, ar.edu.utn.frc.tup.piv.llm.domain.help.HelpTitleKey.of(TITLE)))
        .thenReturn(Optional.empty());

    assertThat(builder.build(HelpAudience.STUDENT, chunksOf(canonical, FEATURE)).orElseThrow().route()).isNull();
  }

  @Test
  void suggestionsAreOnePerExistingBlock() {
    HelpChatGuide guide = builder.build(HelpAudience.STUDENT, chunksOf(canonical, FEATURE)).orElseThrow();

    assertThat(guide.suggestions().stream().map(HelpChatGuide.Suggestion::label))
        .containsExactly("¿Qué es?", "¿Qué esperar al terminar?", "Errores comunes");

    List<HelpManualChunk> noErrors = chunksOf(canonical, FEATURE).stream()
        .filter(chunk -> chunk.section().blockType() != HelpBlockType.ERRORES).toList();
    assertThat(builder.build(HelpAudience.STUDENT, noErrors).orElseThrow().suggestions().stream()
        .map(HelpChatGuide.Suggestion::label)).containsExactly("¿Qué es?", "¿Qué esperar al terminar?");
  }

  @Test
  void withoutAnyImageThereIsNoGuide() {
    when(images.findByFeature(MANUAL_ID, FEATURE)).thenReturn(List.of());

    assertThat(builder.build(HelpAudience.STUDENT, chunksOf(canonical, FEATURE))).isEmpty();
  }

  @Test
  void detailsWithOnlyBoldAreNotEnoughForAGuide() {
    List<HelpStepDetail> onlyBold = List.of(new HelpStepDetail(FEATURE, HelpBlockType.PROCEDIMIENTO, 0, "**x**", null));
    when(images.findByFeature(MANUAL_ID, FEATURE)).thenReturn(onlyBold);

    assertThat(builder.build(HelpAudience.STUDENT, chunksOf(canonical, FEATURE))).isEmpty();
  }

  @Test
  void noBlocksMeansNoGuide() {
    assertThat(builder.build(HelpAudience.STUDENT, List.of())).isEmpty();
  }

  @Test
  void boldKeepsItsMarksInTheStepTextAndBulletsTravelPlain() {
    String body = "# 9. Área de prueba\n\n## 9.1 Guardar algo\n\n"
        + "### 2. Ubicación en la Interfaz\n\n- **Ruta de Navegación Exacta:** Menú › «Guardar».\n\n"
        + "### 3. Procedimiento Paso a Paso\n\n"
        + "1. Tocá **Guardar** en la pantalla.\n"
        + "   ![Botón Guardar resaltado](img/001.webp \"zona: 10 10 20 10\")\n"
        + "   - Primera viñeta.\n   - Segunda viñeta.\n"
        + "2. Listo, sin negrita.\n";
    HelpMarkdownManualReader.Result result = readBody(body, 1);
    when(images.findByFeature(MANUAL_ID, "9.1")).thenReturn(detailsOf(result, "9.1"));

    HelpChatGuide guide = builder.build(HelpAudience.STUDENT, chunksOf(result, "9.1")).orElseThrow();

    assertThat(guide.steps()).hasSize(2);
    assertThat(guide.steps().get(0).text()).isEqualTo("Tocá **Guardar** en la pantalla.");
    assertThat(guide.steps().get(0).details()).containsExactly("Primera viñeta.", "Segunda viñeta.");
    assertThat(guide.steps().get(0).image().altText()).isEqualTo("Botón Guardar resaltado");
    assertThat(guide.steps().get(1).text()).isEqualTo("Listo, sin negrita.");
    assertThat(guide.steps().get(1).image()).isNull();
    assertThat(guide.location()).containsExactly("Menú", "«Guardar»");
    assertThat(guide.note()).isNull();
    assertThat(guide.stepCount()).isEqualTo(2);
  }

  @Test
  void aRouteWithoutLabelOrWithoutNoteGivesNoCrumbsOrNote() {
    HelpManualChunk logic = chunk("LOGICA", HelpBlockType.LOGICA, "Propósito y Concepto: Sirve para algo.");
    HelpManualChunk place = chunk("UBICACION", HelpBlockType.UBICACION, "Abrí algo.");
    HelpManualChunk steps = chunk("PROC", HelpBlockType.PROCEDIMIENTO, "1. Hacé esto.");
    when(images.findByFeature(MANUAL_ID, "9.9")).thenReturn(List.of(new HelpStepDetail("9.9",
        HelpBlockType.PROCEDIMIENTO, 0, null, new HelpStepImage(UUID.randomUUID(), "alt", List.of(), 10, 10))));

    HelpChatGuide guide = builder.build(HelpAudience.STUDENT, List.of(logic, place, steps)).orElseThrow();

    assertThat(guide.location()).isEmpty();
    assertThat(guide.note()).isNull();
    assertThat(guide.steps().stream().map(HelpChatGuide.Step::kind)).containsExactly("LOCATION", "STEP");
    assertThat(guide.suggestions()).extracting(HelpChatGuide.Suggestion::label).containsExactly("¿Qué es?");
  }

  @Test
  void aRouteThatEndsWithAPeriodDropsItAndHasNoNote() {
    HelpManualChunk place = chunk("UBICACION", HelpBlockType.UBICACION,
        "Ruta de Navegación Exacta: Menú › «Perfil».");
    HelpManualChunk steps = chunk("PROC", HelpBlockType.PROCEDIMIENTO, "1. Hacé esto.");
    when(images.findByFeature(MANUAL_ID, "9.9")).thenReturn(List.of(new HelpStepDetail("9.9",
        HelpBlockType.PROCEDIMIENTO, 0, null, new HelpStepImage(UUID.randomUUID(), "alt", List.of(), 10, 10))));

    HelpChatGuide guide = builder.build(HelpAudience.STUDENT, List.of(place, steps)).orElseThrow();

    assertThat(guide.location()).containsExactly("Menú", "«Perfil»");
    assertThat(guide.note()).isNull();
  }

  private static HelpManualChunk chunk(String name, HelpBlockType type, String content) {
    return new HelpManualChunk(UUID.randomUUID(), MANUAL_ID, 1, type.ordinal(), content,
        new HelpSectionRef(9, "Área", "9.9", "Algo " + name, type), null);
  }
}
