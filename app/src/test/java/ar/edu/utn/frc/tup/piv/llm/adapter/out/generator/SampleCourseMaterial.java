package ar.edu.utn.frc.tup.piv.llm.adapter.out.generator;

import ar.edu.utn.frc.tup.piv.llm.domain.generator.MaterialDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.SourceFragment;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

/**
 * RAG de prueba con la forma que tendría el real: documentos (como {@code rag_documents}: curso-cohorte,
 * nombre, páginas, activo) y fragmentos (como {@code rag_chunks}: documento, página, posición y texto).
 * Simula un curso de Estructuras de datos con material de dos documentos activos, uno retirado y uno
 * de otra cohorte. Los identificadores son fijos para que las pruebas sean repetibles.
 */
public final class SampleCourseMaterial {

  /** Curso-cohorte dueño del material activo. */
  public static final UUID COHORT = id("cohorte-estructuras-2026");
  /** Otra cohorte, con material que nunca debe usarse. */
  public static final UUID OTHER_COHORT = id("cohorte-otro-curso-2026");

  /** Apuntes de la cursada, activos. */
  public static final MaterialDocument NOTES =
      new MaterialDocument(id("doc-apuntes"), "Apuntes de Estructuras de datos.pdf", 4);
  /** Guía de trabajos prácticos, activa. */
  public static final MaterialDocument GUIDE =
      new MaterialDocument(id("doc-guia"), "Guia de TP Listas y arboles.pdf", 3);
  /** Apuntes de una cursada anterior, retirados. */
  public static final MaterialDocument RETIRED =
      new MaterialDocument(id("doc-retirado"), "Apuntes 2024 (retirado).pdf", 2);
  /** Documento de otra cohorte. */
  public static final MaterialDocument FOREIGN =
      new MaterialDocument(id("doc-ajeno"), "Apuntes de otro curso.pdf", 2);

  private static final List<String> NOTES_TEXT =
      List.of(
          "Una lista enlazada es una estructura formada por nodos; cada nodo guarda un dato y una"
              + " referencia al nodo siguiente, por lo que insertar al inicio cuesta tiempo constante.",
          "El acceso por posición en una lista enlazada es lineal porque hay que recorrer los nodos"
              + " desde la cabeza hasta llegar al elemento buscado.",
          "Una pila sigue la política LIFO: el último elemento en entrar es el primero en salir, y"
              + " sus operaciones básicas son apilar y desapilar.",
          "Una cola sigue la política FIFO: el primer elemento en entrar es el primero en salir, y"
              + " se usa para modelar turnos y procesos en espera.",
          "Un árbol binario de búsqueda mantiene a la izquierda las claves menores y a la derecha las"
              + " mayores, lo que permite buscar en tiempo logarítmico si está balanceado.",
          "El recorrido inorden de un árbol binario de búsqueda visita las claves en orden creciente:"
              + " primero el subárbol izquierdo, después la raíz y por último el derecho.",
          "Una tabla hash calcula la posición de una clave con una función hash; cuando dos claves"
              + " caen en la misma posición se produce una colisión que debe resolverse.",
          "El encadenamiento resuelve las colisiones guardando en cada posición una lista con todas"
              + " las claves que comparten el mismo valor hash.");

  private static final List<String> GUIDE_TEXT =
      List.of(
          "Ejercicio 1: implementar una lista enlazada simple con los métodos agregar, buscar y"
              + " eliminar, y justificar la complejidad de cada uno.",
          "Ejercicio 2: invertir una lista enlazada sin usar memoria adicional proporcional al tamaño"
              + " de la lista, recorriéndola una sola vez.",
          "Ejercicio 3: implementar un árbol binario de búsqueda con inserción y recorrido inorden, y"
              + " comprobar que el recorrido devuelve las claves ordenadas.",
          "Ejercicio 4: calcular la altura de un árbol binario y explicar cómo afecta el balanceo al"
              + " costo de la búsqueda.",
          "Ejercicio 5: simular una tabla hash con encadenamiento y contar cuántas colisiones aparecen"
              + " al insertar cincuenta claves.",
          "Ejercicio 6: comparar el uso de una pila y de una cola para recorrer un grafo y describir"
              + " qué orden de visita produce cada una.");

  private static final List<String> RETIRED_TEXT =
      List.of(
          "Contenido del programa anterior que ya no se dicta: ordenamiento burbuja como método"
              + " principal de la cursada.",
          "Contenido retirado: arreglos de tamaño fijo como única estructura de la materia.");

  private static final List<String> FOREIGN_TEXT =
      List.of(
          "Material de otro curso: normalización de bases de datos hasta tercera forma normal.",
          "Material de otro curso: diagramas de entidad relación y claves foráneas.");

  private SampleCourseMaterial() { }

  /**
   * Material completo del curso de ejemplo.
   *
   * @return adaptador cargado con documentos activos, uno retirado y uno de otra cohorte
   */
  public static InMemoryGeneratorMaterialAdapter load() {
    InMemoryGeneratorMaterialAdapter material = new InMemoryGeneratorMaterialAdapter();
    add(material, COHORT, NOTES, NOTES_TEXT);
    add(material, COHORT, GUIDE, GUIDE_TEXT);
    add(material, COHORT, RETIRED, RETIRED_TEXT);
    material.retire(RETIRED.id());
    add(material, OTHER_COHORT, FOREIGN, FOREIGN_TEXT);
    return material;
  }

  /**
   * Fragmentos de un documento tal como los guarda el material, en orden de posición.
   *
   * @param document documento de origen
   * @return fragmentos del documento
   */
  public static List<SourceFragment> fragmentsOf(MaterialDocument document) {
    List<String> texts =
        switch (document.name()) {
          case "Apuntes de Estructuras de datos.pdf" -> NOTES_TEXT;
          case "Guia de TP Listas y arboles.pdf" -> GUIDE_TEXT;
          case "Apuntes 2024 (retirado).pdf" -> RETIRED_TEXT;
          default -> FOREIGN_TEXT;
        };
    return fragments(document, texts);
  }

  private static void add(
      InMemoryGeneratorMaterialAdapter material,
      UUID cohort,
      MaterialDocument document,
      List<String> texts) {
    material.addDocument(cohort, document);
    fragments(document, texts).forEach(material::addFragment);
  }

  /** Dos fragmentos por página, como si cada página se partiera en dos chunks. */
  private static List<SourceFragment> fragments(MaterialDocument document, List<String> texts) {
    return IntStream.range(0, texts.size())
        .mapToObj(
            index ->
                new SourceFragment(
                    id(document.name() + "#" + index),
                    document.id(),
                    document.name(),
                    index / 2 + 1,
                    index,
                    texts.get(index)))
        .toList();
  }

  private static UUID id(String seed) {
    return UUID.nameUUIDFromBytes(seed.getBytes(StandardCharsets.UTF_8));
  }
}
