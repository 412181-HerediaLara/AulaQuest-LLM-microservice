package ar.edu.utn.frc.tup.piv.llm.application.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Genera propuestas de casos sintéticos de golden set con IA. */
@Service
public class SyntheticGoldenSetProposalService {
  /** Cantidad máxima de casos que se proponen en una sola llamada. */
  private static final int MAX_PROPOSED_CASES = 10;
  /** Cantidad de plantillas de ejemplo disponibles, para rotarlas. */
  private static final int SAMPLE_TEMPLATE_COUNT = 3;
  /** Clave del rol del emisor en un turno del transcript de muestra. */
  private static final String ROLE = "role";
  /** Valor de rol para los turnos del alumno en el transcript de muestra. */
  private static final String STUDENT = "STUDENT";
  /** Clave del texto de un turno del transcript de muestra. */
  private static final String CONTENT = "content";
  /** Clave de la posición de un turno dentro del transcript de muestra. */
  private static final String POSITION = "position";
  /** Índice de plantilla de muestra: recursión con caso base. */
  private static final int SAMPLE_RECURSION = 0;
  /** Índice de plantilla de muestra: MergeSort sobre listas enlazadas. */
  private static final int SAMPLE_MERGESORT = 1;
  /** Mapper Jackson usado para construir los casos de muestra. */
  private final ObjectMapper mapper;

  /** @param mapperParam mapper Jackson usado para construir los casos */
  public SyntheticGoldenSetProposalService(ObjectMapper mapperParam) {
    this.mapper = mapperParam;
  }

  /** Propone casos sintéticos de golden set (fixture provisorio, sin generación
   * real por LLM todavía) rotando entre plantillas de ejemplo.
   * @param courseId id del curso/cohorte (reservado, no usado aún)
   * @param count cantidad de casos pedidos; se acota entre 1 y
   *     {@value #MAX_PROPOSED_CASES}
   * @return propuesta con los casos generados */
  public SyntheticProposalResult propose(UUID courseId, int count) {
    int safeCount = Math.max(1, Math.min(count, MAX_PROPOSED_CASES));
    List<SyntheticCaseProposal> items = new ArrayList<>();

    for (int i = 0; i < safeCount; i++) {
      items.add(createSampleProposal(i));
    }

    return new SyntheticProposalResult(UUID.randomUUID(), "COMPLETED", items);
  }

  private SyntheticCaseProposal createSampleProposal(int index) {
    UUID caseId = UUID.randomUUID();
    int sampleIndex = index % SAMPLE_TEMPLATE_COUNT;

    String challengeId;
    String statement;
    ArrayNode transcript = mapper.createArrayNode();

    if (sampleIndex == SAMPLE_RECURSION) {
      challengeId = "ch-rec-01";
      statement = "Algoritmo recursivo: cálculo de potencia con exponente entero.";
      transcript
          .addObject()
          .put(ROLE, STUDENT)
          .put(
              CONTENT,
              "¿Por qué mi función recursiva entra en bucle infinito si le paso exponente 0?")
          .put(POSITION, 0);
      transcript
          .addObject()
          .put(ROLE, "TUTOR")
          .put(
              CONTENT,
              "Revisá el caso base. Para exponente 0, cualquier número no nulo elevado a 0 debe"
                  + " retornar 1 inmediatamente sin volver a llamarse.")
          .put(POSITION, 1);
      transcript
          .addObject()
          .put(ROLE, STUDENT)
          .put(
              CONTENT,
              "Entendido, tenía la condición `n < 0` en lugar de `n == 0`. Ahora funciona"
                  + " correctamente.")
          .put(POSITION, 2);
    } else if (sampleIndex == SAMPLE_MERGESORT) {
      challengeId = "ch-sort-02";
      statement = "Implementación de ordenamiento MergeSort sobre listas enlazadas.";
      transcript
          .addObject()
          .put(ROLE, STUDENT)
          .put(
              CONTENT,
              "¿Cómo divido la lista enlazada a la mitad de forma eficiente en MergeSort?")
          .put(POSITION, 0);
      transcript
          .addObject()
          .put(ROLE, "TUTOR")
          .put(
              CONTENT,
              "Podés usar la técnica de punteros rápido y lento (tortuga y liebre). Cuando el"
                  + " rápido llega al final, el lento está justo en el punto medio.")
          .put(POSITION, 1);
      transcript
          .addObject()
          .put(ROLE, STUDENT)
          .put(
              CONTENT,
              "Excelente idea, con eso evito recorrer dos veces la lista para contar los nodos.")
          .put(POSITION, 2);
    } else {
      challengeId = "ch-hash-03";
      statement = "Manejo de colisiones en Tabla Hash mediante direccionamiento abierto.";
      transcript
          .addObject()
          .put(ROLE, STUDENT)
          .put(
              CONTENT,
              "Al eliminar un elemento en direccionamiento abierto con exploración lineal, ¿por qué"
                  + " no puedo dejar la celda como nula?")
          .put(POSITION, 0);
      transcript
          .addObject()
          .put(ROLE, "TUTOR")
          .put(
              CONTENT,
              "Si dejás la celda nula, la búsqueda de elementos posteriores con el mismo hash se"
                  + " detendrá prematuramente creyendo que no existen. Se debe marcar con una"
                  + " bandera 'BORRADO'.")
          .put(POSITION, 1);
      transcript
          .addObject()
          .put(ROLE, STUDENT)
          .put(
              CONTENT,
              "Claro, la búsqueda lineal corta al encontrar null. Usando la marca de borrado sigue"
                  + " buscando.")
          .put(POSITION, 2);
    }

    ObjectNode challengeCtx = mapper.createObjectNode();
    challengeCtx.put("externalChallengeId", challengeId);
    challengeCtx.put("statement", statement);

    return new SyntheticCaseProposal(
        caseId, transcript, challengeCtx, "Generador Asistido / LLM", "DRAFT");
  }

  public record SyntheticProposalResult(UUID id, String state, List<SyntheticCaseProposal> items) { }

  public record SyntheticCaseProposal(
      UUID id, JsonNode transcript, JsonNode challengeContext, String author, String reviewState) { }
}
