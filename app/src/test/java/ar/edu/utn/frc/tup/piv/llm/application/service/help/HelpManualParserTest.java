package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPdfExtractionException;
import java.util.List;
import java.util.Map;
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
  void aNumberedStepThatStartsWithABlockNameDoesNotCutTheProcedure() {
    List<HelpParsedFeature> features = parser.parse(List.of(new HelpExtractedPage(1, """
        7.1 Buscar
        3. Procedimiento Paso a Paso
        1. Abrí la pantalla.
        2. Ubicación del botón: arriba a la derecha.
        3. Resultado de la búsqueda: revisá la tabla.
        """)));

    String procedure = features.get(0).blocks().get(HelpBlockType.PROCEDIMIENTO);
    assertThat(procedure).contains("Ubicación del botón", "Resultado de la búsqueda");
    assertThat(features.get(0).blocks()).containsOnlyKeys(HelpBlockType.PROCEDIMIENTO);
  }

  @Test
  void aHeadingOutOfOrderOrWithAnotherNumberIsNotABlock() {
    List<HelpParsedFeature> features = parser.parse(List.of(new HelpExtractedPage(1, """
        7.1 Buscar
        1. Lógica del Sistema
        Regla uno.
        3. Resultado esperado
        Sigue siendo lógica.
        5. Errores Comunes
        Si falla, reintentá.
        """)));

    assertThat(features.get(0).blocks().get(HelpBlockType.LOGICA)).contains("Regla uno.", "Sigue siendo lógica.");
    assertThat(features.get(0).blocks()).containsKeys(HelpBlockType.LOGICA, HelpBlockType.ERRORES);
    assertThat(features.get(0).blocks()).doesNotContainKey(HelpBlockType.RESULTADO);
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

  @Test
  void duplicatedFeatureNumberIsRejected() {
    var pages = List.of(new HelpExtractedPage(1, """
        12.2 Primera
        3. Procedimiento Paso a Paso
        Hacé clic.
        """), new HelpExtractedPage(7, """
        12.2 Repetida
        3. Procedimiento Paso a Paso
        Hacé otro clic.
        """));

    assertThatThrownBy(() -> parser.parse(pages))
        .isInstanceOf(HelpPdfExtractionException.class)
        .hasMessageContaining("12.2")
        .hasMessageContaining("«Primera» (página 1)")
        .hasMessageContaining("«Repetida» (página 7)")
        .hasMessageContaining("índice");
  }

  @Test
  void duplicatedFeatureMessageStaysWithinTheFailureReasonLimit() {
    String longTitle = "T".repeat(300);
    var pages = List.of(new HelpExtractedPage(1, """
        12.2 %s
        3. Procedimiento Paso a Paso
        Hacé clic.
        12.2 %s
        3. Procedimiento Paso a Paso
        Hacé otro clic.
        """.formatted(longTitle, longTitle)));

    assertThatThrownBy(() -> parser.parse(pages))
        .isInstanceOf(HelpPdfExtractionException.class)
        .satisfies(error -> org.assertj.core.api.Assertions.assertThat(error.getMessage().length())
            .isLessThan(500));
  }

  private static final String TOC = """
      13. Tu cuenta y la gestión de usuarios....................................... 5
      13.1 Activar tu acceso desde la invitación..................................5
      1. Lógica del Sistema y Reglas de Negocio...................................5
      5. Errores Comunes, Límites y Reversibilidad.................................6
      13.2 Quitar un email de la lista blanca y reenviar el enlace de invitación....6
      1. Lógica del Sistema y Reglas de Negocio...................................6
      5. Errores Comunes, Límites y Reversibilidad.................................7
      """;

  private static final String BODY = """
      13. Tu cuenta y la gestión de usuarios, invitaciones y
      solicitudes de acceso
      13.1 Activar tu acceso desde la invitación de tu institución: datos, foto y
      términos
      1. Lógica del Sistema y Reglas de Negocio
      Propósito y Concepto: Completás tus datos.
      13.2 Quitar un email de la lista blanca y reenviar el enlace de invitación
      1. Lógica del Sistema y Reglas de Negocio
      Propósito y Concepto: Seguir las invitaciones.
      """;

  @Test
  void tableOfContentsIsIgnoredEvenWhenTheGroupTitleIsSplit() {
    List<HelpParsedFeature> features = parser.parse(List.of(
        new HelpExtractedPage(1, TOC), new HelpExtractedPage(2, BODY)));

    assertThat(features).extracting(HelpParsedFeature::featureNumber).containsExactly("13.1", "13.2");
    assertThat(features.get(0).groupTitle())
        .isEqualTo("Tu cuenta y la gestión de usuarios, invitaciones y solicitudes de acceso");
    assertThat(features.get(0).pageNumber()).isEqualTo(2);
  }

  @Test
  void splitFeatureTitleIsJoinedButAParagraphIsNot() {
    List<HelpParsedFeature> features = parser.parse(List.of(new HelpExtractedPage(1, BODY)));

    assertThat(features.get(0).featureTitle())
        .isEqualTo("Activar tu acceso desde la invitación de tu institución: datos, foto y términos");
    assertThat(features.get(1).featureTitle())
        .isEqualTo("Quitar un email de la lista blanca y reenviar el enlace de invitación");
  }

  @Test
  void textBeforeTheFirstHeadingEndingInPeriodIsNotPartOfTheTitle() {
    List<HelpParsedFeature> features = parser.parse(List.of(new HelpExtractedPage(1, """
        5. Soporte
        5.1 Pedir ayuda
        Esta guía explica cómo pedir ayuda.
        1. Lógica del Sistema y Reglas de Negocio
        Propósito y Concepto: Pedir ayuda.
        """)));

    assertThat(features.get(0).featureTitle()).isEqualTo("Pedir ayuda");
  }

  @Test
  void aFeatureRepeatedInTheBodyIsStillRejectedWhenThereIsATableOfContents() {
    var pages = List.of(new HelpExtractedPage(1, TOC), new HelpExtractedPage(2, BODY),
        new HelpExtractedPage(3, """
            13.1 Activar otra vez
            1. Lógica del Sistema y Reglas de Negocio
            Propósito y Concepto: Repetida.
            """));

    assertThatThrownBy(() -> parser.parse(pages))
        .isInstanceOf(HelpPdfExtractionException.class)
        .hasMessageContaining("13.1")
        .hasMessageContaining("(página 3)");
  }

  @Test
  void bulletsAndZeroWidthSpacesAreRemovedAndStepsAreNotNumberedTwice() {
    String zero = "\u200B";
    List<HelpParsedFeature> features = parser.parse(List.of(new HelpExtractedPage(1, String.join("\n",
        "3. Desafíos", "3.1 Encontrar un desafío", "1. Lógica del Sistema y Reglas de Negocio",
        "●" + zero + " Propósito y Concepto: Un desafío es una actividad.",
        "○" + zero + " Te falta completar un nodo previo.", "3. Procedimiento Paso a Paso",
        "1." + zero + " Entrá a Cursos.", "2." + zero + " Abrí tu curso."))));

    Map<HelpBlockType, String> blocks = features.get(0).blocks();
    assertThat(blocks.get(HelpBlockType.LOGICA))
        .isEqualTo("Propósito y Concepto: Un desafío es una actividad.\nTe falta completar un nodo previo.");
    assertThat(blocks.get(HelpBlockType.PROCEDIMIENTO)).isEqualTo("1. Entrá a Cursos.\n2. Abrí tu curso.");
  }

  @Test
  void numberedListInsideAnotherBlockIsNotMistakenForAGroup() {
    List<HelpParsedFeature> features = parser.parse(List.of(new HelpExtractedPage(1, """
        5. Soporte
        5.1 Pedir ayuda
        5. Errores Comunes, Límites y Reversibilidad
        1. Si no carga, recargá la página.
        2. Si sigue, avisá al equipo.
        5.2 Otra cosa
        3. Procedimiento Paso a Paso
        Tocá «Aceptar».
        """)));

    assertThat(features).extracting(HelpParsedFeature::featureNumber).containsExactly("5.1", "5.2");
    assertThat(features.get(0).groupTitle()).isEqualTo("Soporte");
    assertThat(features.get(0).blocks().get(HelpBlockType.ERRORES))
        .isEqualTo("1. Si no carga, recargá la página.\n2. Si sigue, avisá al equipo.");
    assertThat(features.get(1).groupTitle()).isEqualTo("Soporte");
  }

  @Test
  void headersAndFootersRepeatedOnMostPagesAreDropped() {
    String header = "Manual de Administración";
    var pages = List.of(
        new HelpExtractedPage(1, header + "\n3.1 Uno\n3. Procedimiento Paso a Paso\nPaso uno.\nPágina 1 de 3"),
        new HelpExtractedPage(2, header + "\nPaso dos.\nPágina 2 de 3"),
        new HelpExtractedPage(3, header + "\nPaso tres.\nPágina 3 de 3"));

    List<HelpParsedFeature> features = parser.parse(pages);

    assertThat(features.get(0).blocks().get(HelpBlockType.PROCEDIMIENTO))
        .isEqualTo("1. Paso uno.\n2. Paso dos.\n3. Paso tres.");
  }

  @Test
  void aLineRepeatedInTheMiddleOfPagesIsKept() {
    var pages = List.of(
        new HelpExtractedPage(1, "3.1 Uno\n3. Procedimiento Paso a Paso\nTocá A.\nTocá repetida.\nTocá B."),
        new HelpExtractedPage(2, "Tocá C.\nTocá repetida.\nTocá D."),
        new HelpExtractedPage(3, "Tocá E.\nTocá repetida.\nTocá F."));

    assertThat(parser.parse(pages).get(0).blocks().get(HelpBlockType.PROCEDIMIENTO).lines()
        .filter(l -> l.contains("repetida")).count()).isEqualTo(3);
  }

  @Test
  void aNumberedLineAtTheVeryEndIsKeptAsContentInsteadOfOpeningAGroup() {
    String text = """
        12. Monitoreo
        12.1 Consultar el Resumen general
        2. Ubicación en la Interfaz
        Ruta de Navegación Exacta: Menú lateral › «Resumen».
        13. Cursos
        """;

    List<HelpParsedFeature> features = parser.parse(List.of(new HelpExtractedPage(1, text)));

    assertThat(features).extracting(HelpParsedFeature::featureNumber).containsExactly("12.1");
    assertThat(features.get(0).blocks().get(HelpBlockType.UBICACION)).contains("13. Cursos");
  }

  @Test
  void rutaDePantallaSeAsociaALaFuncionalidadAbierta() {
    List<HelpParsedFeature> features = parser.parse(List.of(new HelpExtractedPage(1, """
        12.1 Consultar el Resumen general
        ruta: /admin/resumen
        1. Lógica del Sistema y Reglas de Negocio
        Propósito y Concepto: El «Resumen» es la pantalla de inicio.
        """)));

    assertThat(features).hasSize(1);
    assertThat(features.get(0).route()).isEqualTo("/admin/resumen");
  }

  @Test
  void rutaDePantallaAceptaMayusculasYEspacios() {
    List<HelpParsedFeature> features = parser.parse(List.of(new HelpExtractedPage(1, """
        12.1 Consultar el Resumen general
        RUTA:   /admin/alerts
        1. Lógica del Sistema y Reglas de Negocio
        Propósito y Concepto: X.
        """)));

    assertThat(features).hasSize(1);
    assertThat(features.get(0).route()).isEqualTo("/admin/alerts");
  }

  @Test
  void funcionSinRutaQuedaConRutaNula() {
    List<HelpParsedFeature> features = parser.parse(List.of(new HelpExtractedPage(1, """
        12.1 Consultar el Resumen general
        1. Lógica del Sistema y Reglas de Negocio
        Propósito y Concepto: X.
        """)));

    assertThat(features).hasSize(1);
    assertThat(features.get(0).route()).isNull();
  }

  @Test
  void rutaInvalidaEsRechazada() {
    assertThatThrownBy(() -> parser.parse(List.of(new HelpExtractedPage(1, """
        12.1 Consultar el Resumen general
        ruta: http://example.com/evil
        1. Lógica del Sistema y Reglas de Negocio
        Propósito y Concepto: X.
        """))))
        .isInstanceOf(HelpPdfExtractionException.class);
  }

  @Test
  void rutaConEsquemaHostOParentSegmentEsRechazada() {
    assertThatThrownBy(() -> parser.parse(List.of(new HelpExtractedPage(1, """
        12.1 Consultar el Resumen general
        ruta: //host/path
        1. Lógica del Sistema y Reglas de Negocio
        Propósito y Concepto: X.
        """))))
        .isInstanceOf(HelpPdfExtractionException.class);

    assertThatThrownBy(() -> parser.parse(List.of(new HelpExtractedPage(1, """
        12.1 Consultar el Resumen general
        ruta: javascript:alert(1)
        1. Lógica del Sistema y Reglas de Negocio
        Propósito y Concepto: X.
        """))))
        .isInstanceOf(HelpPdfExtractionException.class);

    assertThatThrownBy(() -> parser.parse(List.of(new HelpExtractedPage(1, """
        12.1 Consultar el Resumen general
        ruta: /a/../b
        1. Lógica del Sistema y Reglas de Negocio
        Propósito y Concepto: X.
        """))))
        .isInstanceOf(HelpPdfExtractionException.class);
  }

  @Test
  void rutaVocalizadaEsRechazada() {
    assertThatThrownBy(() -> parser.parse(List.of(new HelpExtractedPage(1, """
        12.1 Consultar el Resumen general
        ruta:
        1. Lógica del Sistema y Reglas de Negocio
        Propósito y Concepto: X.
        """))))
        .isInstanceOf(HelpPdfExtractionException.class);
  }
  @Test
  void contentEndingInSpacedNumbersIsNotAnIndexEntry() {
    var features = parser.parse(List.of(new HelpExtractedPage(1,
        "12.1 Acceder\n3. Procedimiento Paso a Paso\nIngresá el código  1234")));
    assertThat(features.get(0).blocks().get(HelpBlockType.PROCEDIMIENTO)).contains("1234");
  }

  @Test
  void normalizedTitlesMustBeUniqueAcrossNumbers() {
    assertThatThrownBy(() -> parser.parse(List.of(new HelpExtractedPage(1,
        "12.1 Configuración\n1. Lógica\nTexto.\n12.2 Configuracion\n1. Lógica\nOtro texto."))))
        .isInstanceOf(HelpPdfExtractionException.class).hasMessageContaining("Título repetido");
  }
}
