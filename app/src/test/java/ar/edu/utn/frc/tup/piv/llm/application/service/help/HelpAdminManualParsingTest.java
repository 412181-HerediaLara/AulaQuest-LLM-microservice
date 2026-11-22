package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import java.io.IOException;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** El manual real de administradores, convertido en un PDF de 20 páginas, pasa por el extractor y el parser. */
class HelpAdminManualParsingTest {

  private List<HelpParsedFeature> parse(boolean keepBlankLines) throws IOException {
    byte[] pdf = HelpManualPdfFixture.pdf(HelpManualPdfFixture.adminManualText(), keepBlankLines);
    return new HelpManualParser().parse(new HelpPdfExtractor().extractPages(pdf)).features();
  }

  private HelpParsedFeature feature(List<HelpParsedFeature> all, String number) {
    return all.stream().filter(f -> f.featureNumber().equals(number)).findFirst().orElseThrow();
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void readsTheTwentyFourFeaturesOfTheGroupWithTheirFiveBlocks(boolean keepBlankLines) throws IOException {
    List<HelpParsedFeature> features = parse(keepBlankLines);

    assertThat(features).extracting(HelpParsedFeature::featureNumber)
        .containsExactlyElementsOf(IntStream.rangeClosed(1, 24).mapToObj(n -> "12." + n).toList());
    assertThat(features).allSatisfy(f -> {
      assertThat(f.groupNumber()).isEqualTo(12);
      assertThat(f.groupTitle())
          .isEqualTo("Monitoreo, reportes, configuración e inteligencia artificial de la plataforma");
      assertThat(f.blocks()).containsOnlyKeys(HelpBlockType.values());
    });
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void headersAndFootersOfThePdfNeverReachTheText(boolean keepBlankLines) throws IOException {
    assertThat(parse(keepBlankLines)).allSatisfy(f -> assertThat(f.blocks().values())
        .noneMatch(text -> text.contains("Manual del Administrador") || text.contains("Página ")));
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void subheadingsInsideTheStepsRestartTheNumbering(boolean keepBlankLines) throws IOException {
    List<HelpParsedFeature> features = parse(keepBlankLines);

    assertThat(feature(features, "12.8").blocks().get(HelpBlockType.PROCEDIMIENTO).lines().toList()).containsExactly(
        "Recordatorio a un alumno",
        "1. En la fila del alumno, tocá «Enviar recordatorio». También podés abrir su «Detalle» y tocar «Redactar recordatorio».",
        "2. En la ventana «Recordatorio pedagógico», revisá o cambiá el texto sugerido del campo «Motivo».",
        "3. Tocá «Enviar», o «Confirmar y enviar» si lo escribiste desde el detalle.",
        "Recordatorio a la lista filtrada",
        "1. Aplicá los filtros «Riesgo» y «Evolución», o la búsqueda, hasta dejar solo a los alumnos a los que querés escribir.",
        "2. Tocá «Avisar a la lista (cantidad)».",
        "3. Escribí el «Motivo» y tocá «Enviar».");
    assertThat(feature(features, "12.15").blocks().get(HelpBlockType.PROCEDIMIENTO).lines()
        .filter(l -> !l.startsWith(" ") && !Character.isDigit(l.charAt(0))).toList())
        .containsExactly("Ver el historial", "Crear un parámetro", "Exportar o dar de baja");
    assertThat(feature(features, "12.19").blocks().get(HelpBlockType.PROCEDIMIENTO).lines()
        .filter(l -> l.startsWith("Etapa")).toList())
        .containsExactly("Etapa 1: preparar la rúbrica", "Etapa 2: lanzar la calibración",
            "Etapa 3: revisar el resultado");
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void aNestedListInsideAStepKeepsTheStepNumbering(boolean keepBlankLines) throws IOException {
    String steps = feature(parse(keepBlankLines), "12.16").blocks().get(HelpBlockType.PROCEDIMIENTO);

    assertThat(steps).startsWith("1. Desplegá el grupo que querés cambiar:\n"
        + "   - «Idioma y región»;\n   - «Formatos»;\n   - «Organización»;\n   - «Período de los reportes»;\n"
        + "   - «Vinculación de repositorios» o «Integración con GitHub».\n"
        + "2. Cambiá el valor.");
    assertThat(steps.lines().filter(l -> Character.isDigit(l.charAt(0))).count()).isEqualTo(5);
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void plainStepsAreNumberedInOrderAndWrappedLinesAreJoined(boolean keepBlankLines) throws IOException {
    String steps = feature(parse(keepBlankLines), "12.2").blocks().get(HelpBlockType.PROCEDIMIENTO);

    assertThat(steps.lines().toList()).hasSize(6);
    assertThat(steps).startsWith("1. Tocá «Nuevo umbral».\n2. En «Indicador a monitorear» (obligatorio), elegí el indicador.");
    assertThat(steps).contains("4. Completá «Límite mínimo», «Límite máximo» o ambos. Al menos uno es obligatorio. "
        + "Los porcentajes van de 0 a 100, y los días, en números enteros no negativos.");
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void listsInOtherBlocksKeepOneLinePerItem(boolean keepBlankLines) throws IOException {
    List<HelpParsedFeature> features = parse(keepBlankLines);

    assertThat(feature(features, "12.22").blocks().get(HelpBlockType.UBICACION).lines().toList()).containsExactly(
        "Ruta de Navegación Exacta: Menú lateral › «Consumo de IA» › pestañas:", "«Resumen»;",
        "«Saldo por proveedor»;", "«Funcionalidades»;", "«Evolución del costo»;", "«Consumo por curso»;",
        "«Créditos»;", "«Sistemas».");
    assertThat(feature(features, "12.2").blocks().get(HelpBlockType.ERRORES).lines().toList()).hasSize(6)
        .first().isEqualTo("Resolución de Errores Frecuentes:");
    assertThat(feature(features, "12.24").blocks().get(HelpBlockType.UBICACION))
        .isEqualTo("Ruta de Navegación Exacta: Menú lateral › «Consumo de IA» › pestaña «Créditos».");
  }
}
