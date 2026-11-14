package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpFeatureRoutePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpManualChunkRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpManualRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpStepImagePort;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManual;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpScope;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class HelpFeatureStepDetailsTest {

  private static final UUID ORG = UUID.randomUUID();
  private static final String FEATURE = HelpChatGuideBuilderTest.FEATURE;

  private static HelpMarkdownManualReader.Result canonical;

  private HelpManualChunkRepositoryPort chunks;
  private HelpStepImagePort images;
  private HelpFeatureQueryService service;

  @BeforeAll
  static void readCanonical() {
    canonical = new HelpMarkdownManualReader().read(HelpMarkdownFixture.canonicalPackage(), HelpAudience.STUDENT);
  }

  @BeforeEach
  void setUp() {
    HelpManualRepositoryPort manuals = mock(HelpManualRepositoryPort.class);
    when(manuals.findActiveSummary(HelpAudience.STUDENT, ORG)).thenReturn(Optional.of(new HelpManual(
        HelpChatGuideBuilderTest.MANUAL_ID, HelpScope.PLATFORM, null, HelpAudience.STUDENT, 3,
        HelpManualStatus.ACTIVE, "m.zip", 1, 0, 1, new byte[0], null, UUID.randomUUID(), Instant.now(),
        Instant.now())));
    chunks = mock(HelpManualChunkRepositoryPort.class);
    images = mock(HelpStepImagePort.class);
    HelpFeatureRoutePort routes = mock(HelpFeatureRoutePort.class);
    when(routes.findByTitleKey(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
        .thenReturn(Optional.empty());
    service = new HelpFeatureQueryService(manuals, chunks, routes, images);
  }

  private void feature(HelpMarkdownManualReader.Result result, String number) {
    when(chunks.findFeatureBlocks(HelpAudience.STUDENT, ORG, number))
        .thenReturn(HelpChatGuideBuilderTest.chunksOf(result, number));
    when(images.findByFeature(HelpChatGuideBuilderTest.MANUAL_ID, number))
        .thenReturn(HelpChatGuideBuilderTest.detailsOf(result, number));
  }

  private static List<HelpItem> items(HelpFeatureDetail detail, HelpBlockType type) {
    return detail.blocks().stream().filter(block -> block.type() == type).findFirst().orElseThrow().items();
  }

  @Test
  void everyStepAndLocationItemCarriesItsImage() {
    feature(canonical, FEATURE);

    HelpFeatureDetail detail = service.detail(HelpAudience.STUDENT, ORG, FEATURE);

    List<HelpItem> steps = items(detail, HelpBlockType.PROCEDIMIENTO);
    assertThat(steps).hasSize(7);
    assertThat(steps).allSatisfy(step -> {
      assertThat(step.image()).isNotNull();
      assertThat(step.image().altText()).isNotBlank();
      assertThat(step.richText()).isNull();
    });
    assertThat(steps.get(3).image().zones()).hasSize(2);
    List<HelpItem> location = items(detail, HelpBlockType.UBICACION);
    List<HelpItem> locationSteps = location.stream().filter(item -> item.label() == null).toList();
    assertThat(locationSteps).hasSize(2).allSatisfy(item -> assertThat(item.image()).isNotNull());
    assertThat(location.stream().filter(item -> item.label() != null)).allSatisfy(item -> {
      assertThat(item.image()).isNull();
      assertThat(item.richText()).isNull();
    });
    // La ubicación del detalle no cambia.
    assertThat(detail.location()).containsExactly("Menú de tu cuenta", "«Mi perfil»",
        "pestaña «Apariencia y color». El menú de tu cuenta también permite cambiar el estilo, el tema y el idioma");
  }

  @Test
  void aBoldStepKeepsPlainTextAndAddsTheRichText() {
    String body = "# 9. Área de prueba\n\n## 9.1 Guardar algo\n\n### 3. Procedimiento Paso a Paso\n\n"
        + "1. Tocá **Guardar** en la pantalla.\n   - Un detalle.\n2. Sin negrita.\n"
        + "### 5. Errores\n\n- **Reversibilidad:** Podés deshacerlo.\n";
    HelpMarkdownManualReader.Result result = HelpChatGuideBuilderTest.readBody(body, 0);
    feature(result, "9.1");

    HelpFeatureDetail detail = service.detail(HelpAudience.STUDENT, ORG, "9.1");

    List<HelpItem> steps = items(detail, HelpBlockType.PROCEDIMIENTO);
    assertThat(steps.get(0).text()).isEqualTo("Tocá Guardar en la pantalla.");
    assertThat(steps.get(0).richText()).isEqualTo("Tocá **Guardar** en la pantalla.");
    assertThat(steps.get(0).image()).isNull();
    assertThat(steps.get(0).children()).hasSize(1);
    assertThat(steps.get(1).richText()).isNull();
  }

  @Test
  void stepsGroupedUnderSubtitlesGetTheirDetailsToo() {
    String body = "# 9. Área de prueba\n\n## 9.1 Guardar algo\n\n### 3. Procedimiento Paso a Paso\n\n"
        + "Primera parte\n\n1. Tocá **Uno**.\n   ![Uno](img/001.webp)\n\nSegunda parte\n\n2. Tocá **Dos**.\n";
    HelpMarkdownManualReader.Result result = HelpChatGuideBuilderTest.readBody(body, 1);
    feature(result, "9.1");

    HelpFeatureDetail detail = service.detail(HelpAudience.STUDENT, ORG, "9.1");

    List<HelpItem> top = items(detail, HelpBlockType.PROCEDIMIENTO);
    assertThat(top).extracting(HelpItem::label).containsExactly("Primera parte", "Segunda parte");
    assertThat(top.get(0).children().get(0).image()).isNotNull();
    assertThat(top.get(0).children().get(0).richText()).isEqualTo("Tocá **Uno**.");
    assertThat(top.get(1).children().get(0).richText()).isEqualTo("Tocá **Dos**.");
    assertThat(top.get(1).children().get(0).image()).isNull();
  }

  @Test
  void aFeatureWithoutDetailsIsExactlyWhatItWasBefore() {
    feature(canonical, "15.21");
    when(images.findByFeature(HelpChatGuideBuilderTest.MANUAL_ID, "15.21")).thenReturn(List.of());

    HelpFeatureDetail detail = service.detail(HelpAudience.STUDENT, ORG, "15.21");

    detail.blocks().forEach(block -> block.items().forEach(HelpFeatureStepDetailsTest::assertPlain));
  }

  private static void assertPlain(HelpItem item) {
    assertThat(item.image()).isNull();
    assertThat(item.richText()).isNull();
    item.children().forEach(HelpFeatureStepDetailsTest::assertPlain);
  }
}
