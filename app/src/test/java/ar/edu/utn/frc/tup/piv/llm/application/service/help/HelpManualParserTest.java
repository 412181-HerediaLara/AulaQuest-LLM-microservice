package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import java.util.List;
import org.junit.jupiter.api.Test;

class HelpManualParserTest {

  private static final String PAGE_ONE = """
      12. Monitoreo, reportes, configuración e inteligencia artificial de la plataforma
      12.1 Consultar el Resumen general del estado de la plataforma
      1. Lógica del Sistema y Reglas de Negocio
      Propósito y Concepto: El «Resumen» es la pantalla de inicio de la administración. Reúne en
      un solo lugar cómo está la plataforma.
      Condiciones Previas: Necesitás una cuenta con rol de administrador.
      2. Ubicación en la Interfaz
      Ruta de Navegación Exacta: Menú lateral › «Resumen».
      3. Procedimiento Paso a Paso
      Entrá a «Resumen» desde el menú lateral.
      Mirá los cuatro indicadores de «Estado de la plataforma»: alertas abiertas, alumnos en
      riesgo alto, satisfacción y datos al día.
      4. Resultado Esperado y Estados del Sistema
      Respuesta Visual Inmediata: Al cambiar el curso, el bloque se recalcula.
      5. Errores Comunes, Límites y Reversibilidad
      Reversibilidad: No aplica: es una pantalla de consulta.
      1
      """;

  private static final String PAGE_TWO = """
      12.2 Configurar umbrales de alerta para vigilar los indicadores de los cursos
      1. Lógica del Sistema y Reglas de Negocio
      Propósito y Concepto: Un umbral fija el rango aceptable de un indicador.
      2. Ubicación en la Interfaz
      Ruta de Navegación Exacta: Menú lateral › «Monitoreo» › pestaña «Alertas y umbrales».
      3. Procedimiento Paso a Paso
      1. Tocá «Nuevo umbral».
      2. Elegí el indicador.
      5. Errores Comunes, Límites y Reversibilidad
      «Ya existe un umbral para el indicador…»: editá el umbral existente.
      13. Cursos
      13.1 Crear un curso
      3. Procedimiento Paso a Paso
      Tocá «Nuevo curso».
      """;

  private final HelpManualParser parser = new HelpManualParser();

  private List<HelpParsedFeature> parse() {
    return parser.parse(List.of(new HelpExtractedPage(1, PAGE_ONE), new HelpExtractedPage(2, PAGE_TWO)));
  }

  @Test
  void readsGroupsFeaturesAndTheirKeys() {
    List<HelpParsedFeature> features = parse();

    assertThat(features).extracting(HelpParsedFeature::featureNumber).containsExactly("12.1", "12.2", "13.1");
    assertThat(features).extracting(HelpParsedFeature::featureTitle).containsExactly(
        "Consultar el Resumen general del estado de la plataforma",
        "Configurar umbrales de alerta para vigilar los indicadores de los cursos",
        "Crear un curso");
    assertThat(features.get(0).groupNumber()).isEqualTo(12);
    assertThat(features.get(0).groupTitle())
        .isEqualTo("Monitoreo, reportes, configuración e inteligencia artificial de la plataforma");
    assertThat(features.get(2).groupNumber()).isEqualTo(13);
    assertThat(features.get(2).groupTitle()).isEqualTo("Cursos");
    assertThat(features).extracting(HelpParsedFeature::pageNumber).containsExactly(1, 2, 2);
  }

  @Test
  void joinsWrappedLinesAndNumbersTheStepsOfUnnumberedProcedures() {
    HelpParsedFeature first = parse().get(0);

    assertThat(first.blocks().get(HelpBlockType.LOGICA)).isEqualTo(
        "Propósito y Concepto: El «Resumen» es la pantalla de inicio de la administración. Reúne en un solo"
            + " lugar cómo está la plataforma.\nCondiciones Previas: Necesitás una cuenta con rol de administrador.");
    assertThat(first.blocks().get(HelpBlockType.PROCEDIMIENTO)).isEqualTo(
        "1. Entrá a «Resumen» desde el menú lateral.\n2. Mirá los cuatro indicadores de «Estado de la plataforma»:"
            + " alertas abiertas, alumnos en riesgo alto, satisfacción y datos al día.");
    assertThat(first.blocks().get(HelpBlockType.UBICACION)).isEqualTo("Ruta de Navegación Exacta: Menú lateral › «Resumen».");
  }

  @Test
  void keepsExistingStepNumbersAndDoesNotMistakeStepsForGroups() {
    HelpParsedFeature second = parse().get(1);

    assertThat(second.blocks().get(HelpBlockType.PROCEDIMIENTO))
        .isEqualTo("1. Tocá «Nuevo umbral».\n2. Elegí el indicador.");
    assertThat(second.blocks()).containsKeys(HelpBlockType.LOGICA, HelpBlockType.UBICACION, HelpBlockType.ERRORES)
        .doesNotContainKey(HelpBlockType.RESULTADO);
  }

  @Test
  void dropsPageNumbersAndKeepsEachFeatureInItsOwnBlocks() {
    HelpParsedFeature first = parse().get(0);

    assertThat(first.blocks().values()).noneMatch(text -> text.equals("1"));
    assertThat(first.blocks().get(HelpBlockType.ERRORES)).isEqualTo("Reversibilidad: No aplica: es una pantalla de consulta.");
  }

  @Test
  void featureWithoutGroupHeadingGetsAGenericGroupTitle() {
    List<HelpParsedFeature> features = parser.parse(List.of(new HelpExtractedPage(1, """
        7.1 Algo suelto
        3. Procedimiento Paso a Paso
        Hacé clic.
        """)));

    assertThat(features).hasSize(1);
    assertThat(features.get(0).groupTitle()).isEqualTo("Área 7");
  }

  @Test
  void textWithoutTheTemplateYieldsNothing() {
    assertThat(parser.parse(List.of(new HelpExtractedPage(1, "Texto libre sin estructura.\nOtra línea.")))).isEmpty();
    assertThat(parser.parse(List.of(new HelpExtractedPage(1, null)))).isEmpty();
    assertThat(parser.parse(List.of())).isEmpty();
  }

  @Test
  void featureWithoutAnyBlockIsDiscarded() {
    assertThat(parser.parse(List.of(new HelpExtractedPage(1, "12.1 Título solo\n13.1 Otro título solo")))).isEmpty();
  }
}
