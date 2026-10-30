package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class StructuralNoiseFilterTest {

  private static final UUID COURSE_ID = UUID.randomUUID();
  private static final UUID DOC_ID = UUID.randomUUID();

  @Test
  void identifiesStandardCoverPageOnPageOne() {
    String coverText = """
        Universidad Tecnológica Nacional
        Facultad Regional Córdoba
        Cátedra de Algoritmos y Estructuras de Datos
        Ciclo Lectivo 2024
        Guía de Trabajos Prácticos
        Profesor: Ing. Juan Pérez
        """;
    DocumentChunk chunk = DocumentChunk.nuevo(COURSE_ID, DOC_ID, "guia.pdf", 1, 0, coverText);

    assertThat(StructuralNoiseFilter.isCover(coverText, 1)).isTrue();
    assertThat(StructuralNoiseFilter.isStructuralNoise(chunk)).isTrue();
  }

  @Test
  void keepsAPracticalAssignmentStatementOnPageOneWithItsDateAndBullets() {
    String statement = """
        Trabajo Práctico 3 - Punteros en C
        Fecha de entrega: 15/10/2026
        - Declarar un puntero a entero y asignarle la dirección de una variable
        - Modificar el valor apuntado y mostrar ambos valores por pantalla
        - Recorrer un arreglo usando aritmética de punteros
        - Explicar la diferencia entre p++ y (*p)++ con un ejemplo propio
        """;
    DocumentChunk chunk = DocumentChunk.nuevo(COURSE_ID, DOC_ID, "tp3.pdf", 1, 0, statement);

    assertThat(StructuralNoiseFilter.isCover(statement, 1)).isFalse();
    assertThat(StructuralNoiseFilter.isStructuralNoise(chunk)).isFalse();
  }

  @Test
  void keepsALongPageOneWithoutSentencePunctuation() {
    String exercises = """
        Guía de Trabajos Prácticos 2026
        Implementar una pila con arreglo estático y controlar el desbordamiento en cada operación
        Implementar una cola circular reutilizando las posiciones liberadas por cada extracción
        Comparar ambas estructuras midiendo inserciones y extracciones con un millón de elementos
        Documentar las decisiones de diseño y los resultados obtenidos en un informe breve
        """;

    assertThat(StructuralNoiseFilter.isCover(exercises, 1)).isFalse();
  }

  @Test
  void identifiesCoverPageWithPunctuationInAbbreviations() {
    String coverText = """
        U.T.N. - Facultad Regional Córdoba.
        Cátedra de Programación II.
        Prof. Carlos Gómez.
        Año 2025.
        """;
    DocumentChunk chunk = DocumentChunk.nuevo(COURSE_ID, DOC_ID, "apunte.pdf", 1, 0, coverText);

    assertThat(StructuralNoiseFilter.isCover(coverText, 1)).isTrue();
    assertThat(StructuralNoiseFilter.isStructuralNoise(chunk)).isTrue();
  }

  @Test
  void doesNotClassifyPageOneAsCoverWhenItContainsNarrativeExplanatoryProse() {
    String chapterText = """
        Unidad 1: Introducción a la Programación Modular.
        En este capítulo analizaremos las ventajas de dividir un problema en módulos independientes.
        Cada función debe encargarse de una única responsabilidad bien definida en el sistema.
        Esto permite reutilizar el código y facilita las pruebas de integración en el software.
        """;
    DocumentChunk chunk = DocumentChunk.nuevo(COURSE_ID, DOC_ID, "libro.pdf", 1, 0, chapterText);

    assertThat(StructuralNoiseFilter.isCover(chapterText, 1)).isFalse();
    assertThat(StructuralNoiseFilter.isStructuralNoise(chunk)).isFalse();
  }

  @Test
  void pageNumberDifferentFromOneIsNotACoverEvenWithCoverMarkers() {
    String text = """
        Universidad Tecnológica Nacional
        Facultad Regional Córdoba
        Profesor titular
        """;
    assertThat(StructuralNoiseFilter.isCover(text, 2)).isFalse();
    assertThat(StructuralNoiseFilter.isCover(text, 10)).isFalse();
  }

  @Test
  void identifiesTableOfContentsWithLeaderDots() {
    String tocText = """
        1. Introducción a la algorítmica ................. 3
        2. Tipos de datos primitivos ...................... 7
        3. Estructuras condicionales y ciclos ............. 15
        4. Arreglos y colecciones ......................... 28
        """;
    DocumentChunk chunk = DocumentChunk.nuevo(COURSE_ID, DOC_ID, "manual.pdf", 2, 0, tocText);

    assertThat(StructuralNoiseFilter.isTableOfContents(tocText)).isTrue();
    assertThat(StructuralNoiseFilter.isStructuralNoise(chunk)).isTrue();
  }

  @Test
  void identifiesTableOfContentsWithExplicitHeading() {
    String tocText = """
        # Índice General
        Unidad 1: Fundamentos de Sistemas Operativos
        Unidad 2: Gestión de Procesos y Concurrencia
        Unidad 3: Memoria Virtual y Paginación
        """;
    DocumentChunk chunk = DocumentChunk.nuevo(COURSE_ID, DOC_ID, "so.pdf", 2, 0, tocText);

    assertThat(StructuralNoiseFilter.isTableOfContents(tocText)).isTrue();
    assertThat(StructuralNoiseFilter.isStructuralNoise(chunk)).isTrue();
  }

  @Test
  void identifiesTableOfContentsWithNumberedEntriesAndPageReferences() {
    String tocText = """
        Capítulo 1: Fundamentos de Java ................ pág. 4
        Capítulo 2: Programación Orientada a Objetos ... pág. 12
        Capítulo 3: Manejo de Excepciones .............. pág. 25
        """;
    DocumentChunk chunk = DocumentChunk.nuevo(COURSE_ID, DOC_ID, "java.pdf", 3, 0, tocText);

    assertThat(StructuralNoiseFilter.isTableOfContents(tocText)).isTrue();
    assertThat(StructuralNoiseFilter.isStructuralNoise(chunk)).isTrue();
  }

  @Test
  void preservesPedagogicalProgrammingContentExplainingArraysAndIndices() {
    String programmingConcept = """
        El índice de un arreglo en Java es un valor entero no negativo que especifica
        la posición de un elemento dentro de la colección. Los índices comienzan en 0
        y el último elemento se encuentra en la posición tamaño menos 1.
        Si se intenta acceder a un índice negativo se producirá una excepción en tiempo de ejecución.
        """;
    DocumentChunk chunk = DocumentChunk.nuevo(COURSE_ID, DOC_ID, "apunte.pdf", 5, 0, programmingConcept);

    assertThat(StructuralNoiseFilter.isTableOfContents(programmingConcept)).isFalse();
    assertThat(StructuralNoiseFilter.isCover(programmingConcept, 5)).isFalse();
    assertThat(StructuralNoiseFilter.isStructuralNoise(chunk)).isFalse();
  }

  @Test
  void identifiesBoilerplateDisclaimersAndBlankPages() {
    String copyright = """
        Todos los derechos reservados. Prohibida la reproducción total o parcial de esta obra
        por cualquier medio sin autorización previa por escrito de los autores.
        """;
    DocumentChunk chunk = DocumentChunk.nuevo(COURSE_ID, DOC_ID, "manual.pdf", 2, 0, copyright);

    assertThat(StructuralNoiseFilter.isBoilerplate(copyright)).isTrue();
    assertThat(StructuralNoiseFilter.isStructuralNoise(chunk)).isTrue();

    String blankNotice = "Esta página fue dejada intencionalmente en blanco.";
    assertThat(StructuralNoiseFilter.isBoilerplate(blankNotice)).isTrue();
  }

  @Test
  void preservesDiagramsAndFiguresEvenOnPageOneOrWithShortCaptions() {
    DocumentChunk diagram = DocumentChunk.nuevo(COURSE_ID, DOC_ID, "doc.pdf", 1, 0, "Diagrama de flujo principal")
        .conClasificacion("DIAGRAM", "img-ref-123");
    DocumentChunk figure = DocumentChunk.nuevo(COURSE_ID, DOC_ID, "doc.pdf", 1, 1, "Figura 1: Arquitectura")
        .conClasificacion("FIGURE", "img-ref-456");

    assertThat(StructuralNoiseFilter.isStructuralNoise(diagram)).isFalse();
    assertThat(StructuralNoiseFilter.isStructuralNoise(figure)).isFalse();
  }

  @Test
  void handlesNullOrBlankInputsSafely() {
    assertThat(StructuralNoiseFilter.isStructuralNoise(null)).isTrue();
    DocumentChunk blankChunk = DocumentChunk.nuevo(COURSE_ID, DOC_ID, "doc.pdf", 1, 0, "   ");
    assertThat(StructuralNoiseFilter.isStructuralNoise(blankChunk)).isTrue();
    assertThat(StructuralNoiseFilter.isCover(null, 1)).isFalse();
    assertThat(StructuralNoiseFilter.isCover("  ", 1)).isFalse();
    assertThat(StructuralNoiseFilter.isCover("Texto", 2)).isFalse();
    assertThat(StructuralNoiseFilter.isCover("Año 2024", 1)).isTrue();
    assertThat(StructuralNoiseFilter.isCover("Universidad Nacional", 1)).isTrue();
    assertThat(StructuralNoiseFilter.isTableOfContents(null)).isFalse();
    assertThat(StructuralNoiseFilter.isTableOfContents("")).isFalse();
    assertThat(StructuralNoiseFilter.isBoilerplate(null)).isFalse();
    assertThat(StructuralNoiseFilter.isBoilerplate("")).isFalse();
    assertThat(StructuralNoiseFilter.hasNarrativeProse(null)).isFalse();
    assertThat(StructuralNoiseFilter.hasNarrativeProse("   ")).isFalse();
    assertThat(StructuralNoiseFilter.countInformativeWords(null)).isZero();
    assertThat(StructuralNoiseFilter.countInformativeWords("   ")).isZero();
  }

  @Test
  void filtersStopwordsAndShortWordsFromInformativeWordCount() {
    String text = "el la los las de del en para con un una algoritmo sistema estructura";
    // 3 palabras útiles: algoritmo, sistema, estructura
    assertThat(StructuralNoiseFilter.countInformativeWords(text)).isEqualTo(3);
  }

  @Test
  void tableChunkChecksOnlyTableOfContentsAndBoilerplate() {
    DocumentChunk normalTable = DocumentChunk.nuevo(COURSE_ID, DOC_ID, "doc.pdf", 1, 0, "| a | b |\n| 1 | 2 |")
        .conClasificacion("TABLE", null);
    assertThat(StructuralNoiseFilter.isStructuralNoise(normalTable)).isFalse();

    String tocInTable = "Índice\nUnidad 1 ....... 5\nUnidad 2 ....... 10";
    DocumentChunk tocTable = DocumentChunk.nuevo(COURSE_ID, DOC_ID, "doc.pdf", 1, 1, tocInTable)
        .conClasificacion("TABLE", null);
    assertThat(StructuralNoiseFilter.isStructuralNoise(tocTable)).isTrue();

    String boilerplateInTable = "Todos los derechos reservados. Prohibida su reproducción.";
    DocumentChunk boilerplateTable = DocumentChunk.nuevo(COURSE_ID, DOC_ID, "doc.pdf", 1, 2, boilerplateInTable)
        .conClasificacion("TABLE", null);
    assertThat(StructuralNoiseFilter.isStructuralNoise(boilerplateTable)).isTrue();
  }

  @Test
  void handlesTableOfContentsCombinationsWithHeadingsAndProse() {
    String headingWithDots = "Sumario\nCapítulo 1 ........... 5";
    assertThat(StructuralNoiseFilter.isTableOfContents(headingWithDots)).isTrue();

    String headingWithEntry = "Tabla de contenidos\nUnidad 1 Introducción pág. 4";
    assertThat(StructuralNoiseFilter.isTableOfContents(headingWithEntry)).isTrue();

    String headingWithNarrativeProse = """
        Índice de Rendimiento
        El índice de rendimiento del sistema permite medir la latencia observada en cada petición.
        Esta métrica nos ayuda a diagnosticar cuellos de botella en la infraestructura de producción.
        """;
    assertThat(StructuralNoiseFilter.isTableOfContents(headingWithNarrativeProse)).isFalse();
  }
}
