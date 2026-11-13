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
  void withoutAKeywordTheAnswerIsTheRouteInOneLineAndTheStepsOnly() {
    String reply = HelpAnswerComposer.featureAnswer(blocks, null, "");

    assertThat(reply).isEqualTo("Claro, te cuento sobre «Configurar umbrales».\n\n"
        + "Dónde encontrarlo:\nMenú lateral\n\n"
        + "Paso a paso:\n1. Tocá «Nuevo umbral».\n\n"
        + "Si querés, preguntame qué es, los errores comunes, qué esperar al terminar o cómo deshacerlo.");
  }

  @Test
  void blocksWithLabelsAndListsAreShownWithoutRepeatingTheManualLabels() {
    String reply = HelpAnswerComposer.featureAnswer(List.of(
        block(HelpBlockType.ERRORES, "Resolución de Errores Frecuentes:\n«Código vencido»: pedí otro.\n"
            + "Límites de Capacidad: 5 intentos.\nReglas y Límites Operativos: Motivos posibles:\n"
            + "Falta el nodo previo.")), HelpBlockType.ERRORES, "");

    assertThat(reply)
        .contains("Resolución de Errores Frecuentes\n   - «Código vencido»: pedí otro.")
        .contains("Límites de Capacidad: 5 intentos.")
        .contains("Reglas y Límites Operativos: Motivos posibles:\n   - Falta el nodo previo.");
  }

  @Test
  void stepsAreNotNumberedTwiceAndHaveNoBulletGlyphs() {
    String reply = HelpAnswerComposer.featureAnswer(List.of(
        block(HelpBlockType.PROCEDIMIENTO, "1. Entrá a Cursos.\n2. Abrí tu curso.")),
        HelpBlockType.PROCEDIMIENTO, "");

    assertThat(reply).contains("Paso a paso:\n1. Entrá a Cursos.\n2. Abrí tu curso.")
        .doesNotContain("1. 1.").doesNotContain("●").doesNotContain("\u200B");
  }

  @Test
  void withoutAPurposeLineTheFirstLineOfTheLogicBlockIsShown() {
    String reply = HelpAnswerComposer.featureAnswer(List.of(
        block(HelpBlockType.LOGICA, "Reglas generales del umbral.\nCondiciones Previas: Administrador.")),
        HelpBlockType.LOGICA, "");

    assertThat(reply).contains("Cómo funciona:\nReglas generales del umbral.")
        .doesNotContain("Condiciones Previas");
  }

  @Test
  void aMultiSegmentRouteIsOneLine() {
    String reply = HelpAnswerComposer.featureAnswer(List.of(
        block(HelpBlockType.UBICACION, "Ruta de Navegación Exacta: Menú lateral › «Monitoreo» › pestaña «Alertas»"),
        block(HelpBlockType.PROCEDIMIENTO, "1. Abrí.")), null, "");

    assertThat(reply).contains("Dónde encontrarlo:\nMenú lateral › «Monitoreo» › pestaña «Alertas»\n\nPaso a paso:");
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
  void disambiguationNamesTheAreaOnlyWhenOptionsComeFromDifferentAreas() {
    String reply = HelpAnswerComposer.disambiguation(List.of(
        new HelpFeatureRef(12, "Monitoreo", "12.2", "Configurar umbrales"),
        new HelpFeatureRef(13, "Cursos", "13.1", "Crear un curso")));

    assertThat(reply).contains("1) Configurar umbrales (Monitoreo)").contains("2) Crear un curso (Cursos)")
        .doesNotContain("12.2").doesNotContain("13.1");
  }

  @Test
  void answersNeverShowTheSectionNumber() {
    assertThat(HelpAnswerComposer.featureAnswer(blocks, null, "")).doesNotContain("12.2");
  }

  @Test
  void disambiguationOmitsTheNumbersAndTheAreaWhenAllOptionsShareIt() {
    String reply = HelpAnswerComposer.disambiguation(List.of(
        new HelpFeatureRef(12, "Monitoreo", "12.2", "Configurar umbrales"),
        new HelpFeatureRef(12, "Monitoreo", "12.4", "Enviar alerta manual")));

    assertThat(reply).contains("¿Cuál te interesa?")
        .contains("1) Configurar umbrales").contains("2) Enviar alerta manual").doesNotContain("Monitoreo")
        .contains("«1» o «la segunda»");
  }

  @Test
  void aManualWithASingleGroupListsItsFeaturesDirectly() {
    List<HelpFeatureRef> one = List.of(
        new HelpFeatureRef(12, "Monitoreo", "12.1", "Consultar el Resumen"),
        new HelpFeatureRef(12, "Monitoreo", "12.2", "Configurar umbrales"));

    assertThat(HelpAnswerComposer.groupsIndex(one)).contains("En «Monitoreo» podés consultar:")
        .contains("- Consultar el Resumen").doesNotContain("áreas con ayuda disponible");
  }

  @Test
  void indexesListGroupsAndFeatures() {
    List<HelpFeatureRef> features = List.of(
        new HelpFeatureRef(13, "Cursos", "13.1", "Crear un curso"),
        new HelpFeatureRef(12, "Monitoreo", "12.1", "Consultar el Resumen"),
        new HelpFeatureRef(12, "Monitoreo", "12.2", "Configurar umbrales"));

    assertThat(HelpAnswerComposer.groupsIndex(features)).contains("- Monitoreo").contains("- Cursos");
    assertThat(HelpAnswerComposer.groupIndex(features.subList(1, 3))).contains("En «Monitoreo» podés consultar:")
        .contains("- Consultar el Resumen").contains("- Configurar umbrales");
  }

  @Test
  void groupsIndexTruncatesLongListsOfAreas() {
    List<HelpFeatureRef> features = java.util.stream.IntStream.rangeClosed(1, 40)
        .mapToObj(i -> new HelpFeatureRef(i, "Area " + i, i + ".1", "Funcionalidad " + i)).toList();

    String reply = HelpAnswerComposer.groupsIndex(features);

    assertThat(reply).contains("- Area 1\n").contains("áreas más.").doesNotContain("- Area 40");
  }
}
