package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentChatSources;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** Elección de las fuentes de una pregunta del cuaderno: nunca deja entrar
 * una fuente propia que no esté lista ni un documento de otro alumno. */
public final class NotebookSelection {

  private NotebookSelection() { }

  /** @param courseCohortId cohorte
   * @param student alumno autenticado
   * @param readyOwn fuentes propias listas
   * @param documentIds documentos elegidos, o {@code null} para todos
   * @param ownSourceIds fuentes propias elegidas, o vacía para todas */
  public record Request(UUID courseCohortId, CallerIdentity student, Set<UUID> readyOwn,
      List<UUID> documentIds, List<UUID> ownSourceIds) { }

  /** @param selection material del curso elegido
   * @param ownSources fuentes propias elegidas */
  public record Chosen(AgentChatSources.Selection selection, Set<UUID> ownSources) { }

  /** @param materials material disponible del alumno
   * @param request fuentes pedidas
   * @return la selección y las fuentes propias elegidas */
  public static Chosen choose(AgentChatSources materials, Request request) {
    List<UUID> ownSourceIds = request.ownSourceIds();
    Set<UUID> chosenOwn = Set.of();
    if (!ownSourceIds.isEmpty()) {
      chosenOwn = request.readyOwn().stream().filter(ownSourceIds::contains)
          .collect(Collectors.toSet());
    } else if (request.documentIds() == null) {
      chosenOwn = request.readyOwn();
    }

    var scope = materials.scope(request.courseCohortId(), request.student());
    Set<UUID> chosenDocs;
    List<String> chosenNames;
    if (request.documentIds() != null) {
      Set<UUID> wanted = Set.copyOf(request.documentIds());
      var chosenList = materials.list(request.courseCohortId(), request.student()).stream()
          .filter(source -> wanted.contains(source.id())).toList();
      chosenDocs = chosenList.stream().map(AgentChatSources.Source::id).collect(Collectors.toSet());
      chosenNames = chosenList.stream().map(AgentChatSources.Source::name).toList();
    } else if (ownSourceIds.isEmpty()) {
      chosenDocs = scope.documents();
      chosenNames = List.of();
    } else {
      chosenDocs = Set.of();
      chosenNames = List.of();
    }

    if (chosenDocs.isEmpty() && chosenOwn.isEmpty()) {
      throw new CodedException(CatalogCodes.LLM_AGENT_CHAT_NO_SOURCES,
          "Elegí al menos una fuente del material para preguntarle al agente");
    }
    return new Chosen(new AgentChatSources.Selection(scope, chosenDocs, chosenNames), chosenOwn);
  }
}
