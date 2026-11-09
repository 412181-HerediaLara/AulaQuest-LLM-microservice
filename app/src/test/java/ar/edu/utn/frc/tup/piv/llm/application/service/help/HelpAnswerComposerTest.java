package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpFeatureRef;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpSectionRef;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class HelpAnswerComposerTest {

  private static HelpManualChunk block(HelpBlockType type, String text) {
    return new HelpManualChunk(UUID.randomUUID(), UUID.randomUUID(), 1, type.ordinal(), text,
        new HelpSectionRef(12, "Monitoreo", "12.2", "Configurar umbrales", type), null);
  }

  private final List<HelpManualChunk> blocks = List.of(
      block(HelpBlockType.ERRORES, "Reversibilidad: editable."),
      block(HelpBlockType.PROCEDIMIENTO, "1. Tocá «Nuevo umbral»."),
      block(HelpBlockType.UBICACION, "Ruta de Navegación Exacta: Menú lateral."),
      block(HelpBlockType.LOGICA, "Propósito y Concepto: Fija el rango.\nCondiciones Previas: Administrador."));

  @Test
  void completeAnswerShowsPurposeLocationAndSteps() {
    String reply = HelpAnswerComposer.featureAnswer(blocks, null, "");

    assertThat(reply).isEqualTo("Claro, te cuento sobre «Configurar umbrales» (12.2).\n\n"
        + "Cómo funciona:\nPropósito y Concepto: Fija el rango.\n\n"
        + "Dónde encontrarlo:\nRuta de Navegación Exacta: Menú lateral.\n\n"
        + "Paso a paso:\n1. Tocá «Nuevo umbral».\n\n"
        + "Si querés, preguntame por los errores comunes, qué esperar al terminar o cómo deshacerlo.");
  }

  @Test
  void withoutAPurposeLineTheFirstLineOfTheLogicBlockIsShown() {
    String reply = HelpAnswerComposer.featureAnswer(List.of(
        block(HelpBlockType.LOGICA, "Reglas generales del umbral.\nCondiciones Previas: Administrador.")), null, "");

    assertThat(reply).contains("Cómo funciona:\nReglas generales del umbral.")
        .doesNotContain("Condiciones Previas");
  }

  @Test
  void stepsAnswerShowsLocationAndStepsWithoutThePurpose() {
    String reply = HelpAnswerComposer.featureAnswer(blocks, HelpBlockType.PROCEDIMIENTO, "");

    assertThat(reply).contains("Dónde encontrarlo:").contains("Paso a paso:").doesNotContain("Cómo funciona");
  }

  @Test
  void singleBlockAnswerShowsOnlyThatBlock() {
    String reply = HelpAnswerComposer.featureAnswer(blocks, HelpBlockType.ERRORES, "");

    assertThat(reply).contains("Errores comunes, límites y reversibilidad:\nReversibilidad: editable.")
        .doesNotContain("Paso a paso").endsWith("¿Querés ver otro apartado? Preguntame por los pasos, "
            + "dónde se encuentra o los errores comunes.");
  }

  @Test
  void missingRequestedBlockSaysSo() {
    String reply = HelpAnswerComposer.featureAnswer(List.of(block(HelpBlockType.LOGICA, "Texto sin propósito.")),
        HelpBlockType.RESULTADO, "");

    assertThat(reply).contains("Este apartado no está detallado en el manual");
  }

  @Test
  void disambiguationListsTheOptionsWithTheirGroup() {
    String reply = HelpAnswerComposer.disambiguation(List.of(
        new HelpFeatureRef(12, "Monitoreo", "12.2", "Configurar umbrales"),
        new HelpFeatureRef(12, "Monitoreo", "12.4", "Enviar alerta manual")));

    assertThat(reply).contains("¿Cuál te interesa?")
        .contains("1) Configurar umbrales (12.2, Monitoreo)").contains("2) Enviar alerta manual (12.4, Monitoreo)")
        .contains("«1» o «la segunda»");
  }

  @Test
  void aManualWithASingleGroupListsItsFeaturesDirectly() {
    List<HelpFeatureRef> one = List.of(
        new HelpFeatureRef(12, "Monitoreo", "12.1", "Consultar el Resumen"),
        new HelpFeatureRef(12, "Monitoreo", "12.2", "Configurar umbrales"));

    assertThat(HelpAnswerComposer.groupsIndex(one)).contains("En «Monitoreo» (12) podés consultar:")
        .contains("- 12.1 Consultar el Resumen").doesNotContain("áreas con ayuda disponible");
  }

  @Test
  void indexesListGroupsAndFeatures() {
    List<HelpFeatureRef> features = List.of(
        new HelpFeatureRef(13, "Cursos", "13.1", "Crear un curso"),
        new HelpFeatureRef(12, "Monitoreo", "12.1", "Consultar el Resumen"),
        new HelpFeatureRef(12, "Monitoreo", "12.2", "Configurar umbrales"));

    assertThat(HelpAnswerComposer.groupsIndex(features)).contains("- 12. Monitoreo").contains("- 13. Cursos");
    assertThat(HelpAnswerComposer.groupIndex(features.subList(1, 3))).contains("En «Monitoreo» (12) podés consultar:")
        .contains("- 12.1 Consultar el Resumen").contains("- 12.2 Configurar umbrales");
  }

  @Test
  void groupsIndexTruncatesLongListsOfAreas() {
    List<HelpFeatureRef> features = java.util.stream.IntStream.rangeClosed(1, 40)
        .mapToObj(i -> new HelpFeatureRef(i, "Area " + i, i + ".1", "Funcionalidad " + i)).toList();

    String reply = HelpAnswerComposer.groupsIndex(features);

    assertThat(reply).contains("- 1. Area 1").contains("áreas más.").doesNotContain("- 40. Area 40");
  }
}
