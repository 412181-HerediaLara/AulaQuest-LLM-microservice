package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpStepImagePort;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpFeatureRoutePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpManualChunkRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpManualRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpFeatureNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpFeatureRef;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManual;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpSourceFormat;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpScope;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpSectionRef;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class HelpFeatureQueryServiceTest {

  private static final UUID ORG = UUID.randomUUID();
  private static final UUID MANUAL_ID = UUID.randomUUID();
  private static final Instant ACTIVATED = Instant.parse("2026-11-08T14:02:11Z");

  private HelpManualRepositoryPort manuals;
  private HelpManualChunkRepositoryPort chunks;
  private HelpFeatureRoutePort routes;
  private HelpFeatureQueryService service;

  @BeforeEach
  void setUp() {
    manuals = mock(HelpManualRepositoryPort.class);
    chunks = mock(HelpManualChunkRepositoryPort.class);
    routes = mock(HelpFeatureRoutePort.class);
    service = new HelpFeatureQueryService(manuals, chunks, routes, mock(HelpStepImagePort.class));
  }

  private void activeManual() {
    when(manuals.findActiveSummary(HelpAudience.ADMIN, ORG)).thenReturn(Optional.of(new HelpManual(
        MANUAL_ID, HelpScope.PLATFORM, null, HelpAudience.ADMIN, 3, HelpManualStatus.ACTIVE, "m.pdf", 1, 1, 1,
        new byte[0], null, UUID.randomUUID(), ACTIVATED, ACTIVATED, HelpSourceFormat.PDF, null)));
  }

  private static HelpManualChunk chunk(int index, String feature, HelpBlockType type, String content) {
    return new HelpManualChunk(UUID.randomUUID(), MANUAL_ID, 4, index, content,
        new HelpSectionRef(12, "Monitoreo", feature, "Título " + feature, type), null);
  }

  @Test
  void indexWithoutAnActiveManualIsEmptyAndNotAnError() {
    when(manuals.findActiveSummary(HelpAudience.ADMIN, ORG)).thenReturn(Optional.empty());

    HelpFeatureIndex index = service.index(HelpAudience.ADMIN, ORG);

    assertThat(index.manual()).isNull();
    assertThat(index.groups()).isEmpty();
  }

  @Test
  void indexGroupsInOrderWithPurposeAndManualData() {
    activeManual();
    when(chunks.listFeatures(HelpAudience.ADMIN, ORG, null)).thenReturn(List.of(
        new HelpFeatureRef(12, "Monitoreo", "12.1", "Uno"),
        new HelpFeatureRef(12, "Monitoreo", "12.2", "Dos"),
        new HelpFeatureRef(13, "Otro", "13.1", "Tres")));
    Map<String, String> logic = new LinkedHashMap<>();
    logic.put("12.1", "Propósito y Concepto: Sirve para uno.\nCondiciones Previas: Rol.");
    logic.put("12.2", "Primera oración. Segunda oración.");
    when(chunks.listFeaturePurposes(HelpAudience.ADMIN, ORG)).thenReturn(logic);

    HelpFeatureIndex index = service.index(HelpAudience.ADMIN, ORG);

    assertThat(index.manual()).isEqualTo(new HelpManualInfo(HelpAudience.ADMIN, 3, ACTIVATED));
    assertThat(index.groups()).extracting(HelpFeatureIndex.Group::number).containsExactly(12, 13);
    assertThat(index.groups().get(0).features()).containsExactly(
        new HelpFeatureIndex.Feature("12.1", "Uno", "Sirve para uno."),
        new HelpFeatureIndex.Feature("12.2", "Dos", "Primera oración."));
    assertThat(index.groups().get(1).features().get(0).purpose()).isEmpty();
  }

  @Test
  void detailKeepsThePurposeOutOfTheBlocksAndSplitsTheLocation() {
    activeManual();
    when(chunks.findFeatureBlocks(HelpAudience.ADMIN, ORG, "12.3")).thenReturn(List.of(
        chunk(0, "12.3", HelpBlockType.LOGICA, "Propósito y Concepto: Lista alertas.\nCondiciones Previas: Rol."),
        chunk(1, "12.3", HelpBlockType.UBICACION, "Ruta de Navegación Exacta: Menú lateral › «Monitoreo»"),
        chunk(2, "12.3", HelpBlockType.PROCEDIMIENTO, "1. Buscá la alerta.")));
    when(chunks.listFeatures(HelpAudience.ADMIN, ORG, null)).thenReturn(List.of());

    HelpFeatureDetail detail = service.detail(HelpAudience.ADMIN, ORG, "12.3");

    assertThat(detail.number()).isEqualTo("12.3");
    assertThat(detail.title()).isEqualTo("Título 12.3");
    assertThat(detail.purpose()).isEqualTo("Lista alertas.");
    assertThat(detail.group()).isEqualTo(new HelpFeatureDetail.Group(12, "Monitoreo"));
    assertThat(detail.manual().version()).isEqualTo(3);
    assertThat(detail.location()).containsExactly("Menú lateral", "«Monitoreo»");
    assertThat(detail.blocks()).extracting(HelpFeatureDetail.Block::type).containsExactly(
        HelpBlockType.LOGICA, HelpBlockType.UBICACION, HelpBlockType.PROCEDIMIENTO);
    assertThat(detail.blocks().get(0).items()).extracting(HelpItem::label).containsExactly("Condiciones Previas");
    assertThat(detail.blocks().get(0).page()).isEqualTo(4);
    assertThat(detail.references()).isEmpty();
  }

  @Test
  void aBlockThatOnlyHeldThePurposeIsLeftOut() {
    activeManual();
    when(chunks.findFeatureBlocks(HelpAudience.ADMIN, ORG, "12.3")).thenReturn(List.of(
        chunk(0, "12.3", HelpBlockType.LOGICA, "Propósito y Concepto: Solo esto."),
        chunk(1, "12.3", HelpBlockType.PROCEDIMIENTO, "1. Paso.")));

    HelpFeatureDetail detail = service.detail(HelpAudience.ADMIN, ORG, "12.3");

    assertThat(detail.purpose()).isEqualTo("Solo esto.");
    assertThat(detail.blocks()).extracting(HelpFeatureDetail.Block::type).containsExactly(HelpBlockType.PROCEDIMIENTO);
    assertThat(detail.location()).isEmpty();
  }

  @Test
  void withoutALogicBlockThePurposeIsTheFirstSentenceOfTheFirstBlock() {
    activeManual();
    when(chunks.findFeatureBlocks(HelpAudience.ADMIN, ORG, "12.3")).thenReturn(List.of(
        chunk(0, "12.3", HelpBlockType.RESULTADO, "Respuesta Visual Inmediata: Aparece un aviso. Y algo más.")));

    assertThat(service.detail(HelpAudience.ADMIN, ORG, "12.3").purpose())
        .isEqualTo("Aparece un aviso.");
  }

  @Test
  void referencesAreUniqueExcludeTheOwnGuideAndOnlyKeepExistingOnes() {
    activeManual();
    when(chunks.findFeatureBlocks(HelpAudience.ADMIN, ORG, "12.3")).thenReturn(List.of(
        chunk(0, "12.3", HelpBlockType.LOGICA,
            "Condiciones Previas: Rol y umbral (ver 12.2).\nOtra vez (ver 12.2), esta misma (ver 12.3) y otra (ver 12.99)."),
        chunk(1, "12.3", HelpBlockType.RESULTADO, "Aparece un aviso (ver 12.7).")));
    when(chunks.listFeatures(HelpAudience.ADMIN, ORG, null)).thenReturn(List.of(
        new HelpFeatureRef(12, "Monitoreo", "12.2", "Configurar umbrales"),
        new HelpFeatureRef(12, "Monitoreo", "12.3", "Esta"),
        new HelpFeatureRef(12, "Monitoreo", "12.7", "Panel docente")));

    HelpFeatureDetail detail = service.detail(HelpAudience.ADMIN, ORG, "12.3");

    assertThat(detail.references()).containsExactly(
        new HelpFeatureDetail.Reference("12.2", "Configurar umbrales"),
        new HelpFeatureDetail.Reference("12.7", "Panel docente"));
    // El texto del bloque no se toca: el «(ver 12.99)» sigue ahí aunque no haya botón.
    assertThat(detail.blocks().get(0).items()).extracting(HelpItem::text)
        .anyMatch(t -> t.contains("(ver 12.99)"));
  }

  @Test
  void aNumberThatDoesNotExistIsNotFound() {
    activeManual();
    when(chunks.findFeatureBlocks(HelpAudience.ADMIN, ORG, "99.9")).thenReturn(List.of());

    assertThatThrownBy(() -> service.detail(HelpAudience.ADMIN, ORG, "99.9"))
        .isInstanceOf(HelpFeatureNotFoundException.class)
        .hasMessageContaining("99.9");
  }

  @Test
  void detailWithoutAnActiveManualIsNotFound() {
    when(manuals.findActiveSummary(HelpAudience.ADMIN, ORG)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.detail(HelpAudience.ADMIN, ORG, "12.3"))
        .isInstanceOf(HelpFeatureNotFoundException.class);
  }

  @Test
  void detailCarriesTheRouteStoredForTheTitleAndNullWithout() {
    activeManual();
    when(chunks.findFeatureBlocks(HelpAudience.ADMIN, ORG, "12.3")).thenReturn(List.of(
        chunk(0, "12.3", HelpBlockType.LOGICA, "Propósito y Concepto: Lista alertas.")));
    when(chunks.listFeatures(HelpAudience.ADMIN, ORG, null)).thenReturn(List.of());
    assertThat(service.detail(HelpAudience.ADMIN, ORG, "12.3").route()).isNull();

    // La clave es el título: la ruta sigue a la guía aunque cambie su número.
    when(routes.findByTitleKey(HelpAudience.ADMIN, "titulo 12 3")).thenReturn(Optional.of("/admin/alerts"));
    assertThat(service.detail(HelpAudience.ADMIN, ORG, "12.3").route()).isEqualTo("/admin/alerts");
  }
}
