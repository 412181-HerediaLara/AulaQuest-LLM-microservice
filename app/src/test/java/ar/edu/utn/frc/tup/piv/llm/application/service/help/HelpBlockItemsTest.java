package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Ítems de cada apartado, sobre el manual real de administradores. */
class HelpBlockItemsTest {

  private static Map<String, HelpParsedFeature> features;

  @BeforeAll
  static void parseTheRealManual() throws IOException {
    byte[] pdf = HelpManualPdfFixture.pdf(HelpManualPdfFixture.adminManualText(), false);
    features = new HelpManualParser().parse(new HelpPdfExtractor().extractPages(pdf)).features().stream()
        .collect(Collectors.toMap(HelpParsedFeature::featureNumber, f -> f));
  }

  private static List<HelpItem> items(String number, HelpBlockType type) {
    return HelpBlockItems.parse(type, features.get(number).blocks().get(type));
  }

  private static HelpItem labeled(List<HelpItem> items, String label) {
    return items.stream().filter(i -> label.equals(i.label())).findFirst().orElseThrow();
  }

  @Test
  void logicSplitsKnownLabelsAndKeepsTheListUnderTheLabelThatOpensIt() {
    List<HelpItem> logic = items("12.3", HelpBlockType.LOGICA);

    assertThat(logic).extracting(HelpItem::label).containsExactly(
        "Propósito y Concepto", "Condiciones Previas", "Reglas y Límites Operativos", "Fórmulas o Criterios de Cálculo");
    assertThat(labeled(logic, "Condiciones Previas").text())
        .isEqualTo("Rol de administrador y al menos un umbral habilitado (ver 12.2).");
    HelpItem rules = labeled(logic, "Reglas y Límites Operativos");
    assertThat(rules.text()).isEmpty();
    assertThat(rules.children()).hasSize(3).allSatisfy(c -> {
      assertThat(c.label()).isNull();
      assertThat(c.children()).isEmpty();
    });
    assertThat(rules.children().get(2).text()).isEqualTo("Las alertas globales no se notifican a alumnos.");
  }

  @Test
  void aListThatFollowsAFormulaLabelWithoutTextBecomesItsChildren() {
    HelpItem formulas = labeled(items("12.22", HelpBlockType.LOGICA), "Fórmulas o Criterios de Cálculo");

    assertThat(formulas.text()).isEmpty();
    assertThat(formulas.children()).hasSize(2);
  }

  @Test
  void plainStepsLoseTheirNumberAndNeverGetALabel() {
    List<HelpItem> steps = items("12.2", HelpBlockType.PROCEDIMIENTO);

    assertThat(steps).hasSize(6).allSatisfy(s -> assertThat(s.label()).isNull());
    assertThat(steps.get(0).text()).isEqualTo("Tocá «Nuevo umbral».");
    assertThat(steps.get(3).text()).startsWith("Completá «Límite mínimo», «Límite máximo» o ambos.");
    assertThat(steps).noneMatch(s -> s.text().matches("^\\d+\\..*"));
  }

  @Test
  void subheadingsRestartTheNumberingAndGroupTheirSteps() {
    List<HelpItem> steps = items("12.8", HelpBlockType.PROCEDIMIENTO);

    assertThat(steps).extracting(HelpItem::label)
        .containsExactly("Recordatorio a un alumno", "Recordatorio a la lista filtrada");
    assertThat(steps).allSatisfy(s -> assertThat(s.text()).isEmpty());
    assertThat(steps.get(0).children()).hasSize(3);
    assertThat(steps.get(1).children()).hasSize(3);
    assertThat(steps.get(1).children().get(0).text()).startsWith("Aplicá los filtros «Riesgo» y «Evolución»");
  }

  @Test
  void subItemsOfAStepAreItsChildren() {
    List<HelpItem> steps = items("12.16", HelpBlockType.PROCEDIMIENTO);

    HelpItem group = steps.get(0);
    assertThat(group.text()).isEqualTo("Desplegá el grupo que querés cambiar:");
    assertThat(group.children()).extracting(HelpItem::text).contains("«Idioma y región»;", "«Formatos»;");
    assertThat(group.children()).hasSize(5);
  }

  @Test
  void locationKeepsTheRouteAsTextAndTheTabsListAsChildren() {
    List<HelpItem> place = items("12.22", HelpBlockType.UBICACION);

    assertThat(place).hasSize(1);
    assertThat(place.get(0).label()).isEqualTo("Ruta de Navegación Exacta");
    assertThat(place.get(0).text()).endsWith("pestañas:");
    assertThat(place.get(0).children()).isNotEmpty();
    assertThat(HelpBlockItems.location(place)).containsExactly("Menú lateral", "«Consumo de IA»", "pestañas");
  }

  @Test
  void locationSplitsTheRouteOnTheArrowAndTrimsEachPart() {
    List<HelpItem> place = items("12.3", HelpBlockType.UBICACION);

    assertThat(HelpBlockItems.location(place))
        .containsExactly("Menú lateral", "«Monitoreo»", "pestaña «Alertas y umbrales»", "pestaña «Alertas»");
    assertThat(HelpBlockItems.location(items("12.1", HelpBlockType.UBICACION)))
        .containsExactly("Menú lateral", "«Resumen»");
    assertThat(HelpBlockItems.location(List.of())).isEmpty();
    assertThat(HelpBlockItems.location(List.of(HelpItem.plain("Menú lateral")))).containsExactly("Menú lateral");
  }

  @Test
  void errorsUseTheQuotedMessageAsLabelAndTheActionAsText() {
    HelpItem errors = labeled(items("12.2", HelpBlockType.ERRORES), "Resolución de Errores Frecuentes");

    assertThat(errors.text()).isEmpty();
    assertThat(errors.children()).hasSize(3);
    assertThat(errors.children().get(0).label()).isEqualTo("Ya existe un umbral para el indicador…");
    assertThat(errors.children().get(0).text()).isEqualTo("editá el umbral existente en vez de crear otro.");
    assertThat(errors.children().get(1).label()).isEqualTo("El valor mínimo no puede ser mayor que el valor máximo.");
  }

  @Test
  void errorsWithoutQuotedMessagesStayAsPlainLines() {
    HelpItem errors = labeled(items("12.16", HelpBlockType.ERRORES), "Resolución de Errores Frecuentes");

    assertThat(errors.children()).hasSize(3).allSatisfy(c -> assertThat(c.label()).isNull());
    assertThat(labeled(items("12.16", HelpBlockType.ERRORES), "Límites de Capacidad").text())
        .isEqualTo("Los períodos de reportes van de 1 a 366 días.");
  }

  @Test
  void aLabelWithTheTextOnTheSameLineKeepsItAndOpensNoList() {
    HelpItem errors = labeled(items("12.1", HelpBlockType.ERRORES), "Resolución de Errores Frecuentes");

    assertThat(errors.text()).startsWith("Si ves «Sin actualizar»");
    assertThat(errors.children()).isEmpty();
  }

  @Test
  void aColonInsideAStepOrAClockTimeNeverMakesALabel() {
    List<HelpItem> steps = HelpBlockItems.parse(HelpBlockType.PROCEDIMIENTO,
        "1. Completá «Límite mínimo»: un número.\n2. Corre a las 10:30: no antes.");
    List<HelpItem> logic = HelpBlockItems.parse(HelpBlockType.LOGICA,
        "Se ejecuta a las 10:30: todos los días.\nCompletá «Límite mínimo»: un número.");

    assertThat(steps).extracting(HelpItem::label).containsOnlyNulls();
    assertThat(steps.get(0).text()).isEqualTo("Completá «Límite mínimo»: un número.");
    assertThat(logic).extracting(HelpItem::label).containsOnlyNulls();
    assertThat(logic.get(0).text()).isEqualTo("Se ejecuta a las 10:30: todos los días.");
  }

  @Test
  void aRenamedLabelDegradesToAParagraphWithoutLabel() {
    List<HelpItem> logic = HelpBlockItems.parse(HelpBlockType.LOGICA, "Objetivo del Sistema: Hace algo.");

    assertThat(logic).hasSize(1);
    assertThat(logic.get(0).label()).isNull();
    assertThat(logic.get(0).text()).isEqualTo("Objetivo del Sistema: Hace algo.");
  }

  @Test
  void knownLabelsMatchWithoutAccentsOrCase() {
    List<HelpItem> logic = HelpBlockItems.parse(HelpBlockType.LOGICA, "PROPOSITO Y CONCEPTO: Sirve.");

    assertThat(logic.get(0).label()).isEqualTo("PROPOSITO Y CONCEPTO");
    assertThat(logic.get(0).text()).isEqualTo("Sirve.");
  }

  @Test
  void everyKnownLabelIsUsedByTheRealManual() {
    Set<String> used = features.values().stream()
        .flatMap(f -> f.blocks().entrySet().stream())
        .flatMap(e -> HelpBlockItems.parse(e.getKey(), e.getValue()).stream())
        .map(HelpItem::label).filter(java.util.Objects::nonNull).collect(Collectors.toSet());

    assertThat(used).containsAll(HelpBlockItems.KNOWN_LABELS);
  }

  @Test
  void noLineOfTheRealManualEndsWithALabelThatTheClosedListMisses() {
    // Un manual con etiquetas nuevas debe fallar acá y no en producción.
    List<String> unknown = features.values().stream()
        .flatMap(f -> f.blocks().entrySet().stream())
        .filter(e -> e.getKey() != HelpBlockType.PROCEDIMIENTO)
        .flatMap(e -> HelpBlockItems.parse(e.getKey(), e.getValue()).stream())
        .filter(i -> i.label() == null && i.text().matches("^[A-ZÁÉÍÓÚ][\\p{L} ]{3,40}:(\\s.*)?$"))
        .map(HelpItem::text).toList();

    assertThat(unknown).isEmpty();
  }

  @Test
  void itemsNeverCarryMarkup() {
    features.values().forEach(f -> f.blocks().forEach((type, text) ->
        assertThat(flatten(HelpBlockItems.parse(type, text)))
            .noneMatch(t -> t.contains("<") || t.contains("](") || t.contains("```")
                || t.startsWith("   - ") || t.matches("^\\d+\\.\\s.*") && type == HelpBlockType.PROCEDIMIENTO)));
  }

  private static List<String> flatten(List<HelpItem> items) {
    return items.stream().flatMap(i -> java.util.stream.Stream.concat(
        java.util.stream.Stream.of(i.text()), flatten(i.children()).stream())).toList();
  }

  @Test
  void purposeIsTheLabeledItemOrElseTheFirstSentence() {
    assertThat(HelpBlockItems.purpose(HelpBlockType.LOGICA, features.get("12.3").blocks().get(HelpBlockType.LOGICA)))
        .startsWith("La pestaña «Alertas» lista las alertas");
    assertThat(HelpBlockItems.purpose(HelpBlockType.LOGICA, "Hace algo útil. Y también otra cosa."))
        .isEqualTo("Hace algo útil.");
    assertThat(HelpBlockItems.purpose(HelpBlockType.LOGICA, "Una sola frase sin punto")).isEqualTo("Una sola frase sin punto");
    assertThat(HelpBlockItems.purpose(HelpBlockType.LOGICA, "")).isEmpty();
    assertThat(HelpBlockItems.purpose(HelpBlockType.LOGICA, null)).isEmpty();
  }

  @Test
  void withoutPurposeDropsOnlyThatItem() {
    List<HelpItem> logic = items("12.3", HelpBlockType.LOGICA);

    assertThat(HelpBlockItems.withoutPurpose(logic)).hasSize(logic.size() - 1)
        .noneMatch(i -> "Propósito y Concepto".equals(i.label()));
  }

  @Test
  void referencesAreCollectedOnceInOrderIncludingLists() {
    assertThat(HelpBlockItems.referencedNumbers(List.of(
        "Rol de administrador (ver 12.2).", "Más datos: ver 12.23 y 12.24. Otra vez (ver 12.2)", "sin referencias")))
        .containsExactly("12.2", "12.23", "12.24");
    assertThat(HelpBlockItems.referencedNumbers(List.of("Versión 3.1 del manual", "ver más abajo"))).isEmpty();
  }

  @Test
  void aStrayIndentedItemWithoutAStepKeepsItsText() {
    List<HelpItem> items = HelpBlockItems.parse(HelpBlockType.PROCEDIMIENTO, "   - suelto\n1. Paso uno");

    assertThat(items).extracting(HelpItem::text).containsExactly("suelto", "Paso uno");
  }

  @Test
  void labelsOnSeparateLinesKeepTheirContent() {
    String logic = HelpBlockRenderer.render(HelpBlockType.LOGICA,
        List.of("Propósito y Concepto:", "Permite consultar alertas."));
    assertThat(HelpBlockItems.purpose(HelpBlockType.LOGICA, logic)).isEqualTo("Permite consultar alertas.");
    String location = HelpBlockRenderer.render(HelpBlockType.UBICACION,
        List.of("Ruta de Navegación Exacta:", "Menú lateral › Alertas."));
    assertThat(HelpBlockItems.location(HelpBlockItems.parse(HelpBlockType.UBICACION, location)))
        .containsExactly("Menú lateral", "Alertas");
  }

  @Test
  void itemChildrenAreRequired() {
    assertThatThrownBy(() -> new HelpItem("a", "b", null))
        .isInstanceOf(NullPointerException.class);
  }
}
