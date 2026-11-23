package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentChatPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookRuntime;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.SummaryPlan;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.TutorProfile;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;

/** Reglas del chat del agente que valen solo como cuaderno del alumno (SDD 19):
 * resumen anterior, corte por intención, perfil del profesor, largo del resumen
 * y revisión de la respuesta. {@link AgentChatService} conserva el flujo común
 * y delega acá; sin cuaderno desplegado, cada paso es el chat de siempre. */
final class NotebookTurn {
  /** Mensajes previos que se leen para encontrar el último resumen. */
  private static final int CONTEXT_MESSAGES = AgentChatService.CONTEXT_MESSAGES;

  /** Búsqueda combinada y fuentes propias del cuaderno, si está desplegado. */
  private final ObjectProvider<NotebookRuntime> runtimeProvider;
  /** Historial del chat, de donde sale el último resumen. */
  private final AgentChatPort chats;
  /** Guardarraíl de salida del cuaderno. */
  private final NotebookReplyGuard replyGuard;
  /** Capa 4 del cuaderno: intención del mensaje. */
  private final NotebookIntentGate intentGate;

  /** @param runtimeParam cuaderno desplegado, o {@code null} si no lo está
   * @param chatsParam historial del chat
   * @param metricsParam métricas de los guardarraíles del cuaderno */
  NotebookTurn(ObjectProvider<NotebookRuntime> runtimeParam, AgentChatPort chatsParam,
      AgentMentionMetrics metricsParam) {
    this.runtimeProvider = runtimeParam;
    this.chats = chatsParam;
    this.replyGuard = new NotebookReplyGuard(metricsParam);
    this.intentGate = new NotebookIntentGate(metricsParam);
  }

  /** Lo que la búsqueda del cuaderno trajo para un turno.
   * @param evidence fragmentos que respaldan la pregunta
   * @param nearby fragmentos cercanos cuando no hay respaldo
   * @param previousSummary último resumen de la conversación, si lo hay
   * @param prior mensajes previos visibles para el alumno
   * @param previousSummaryId id de ese resumen, que trae su plan (SDD 22) */
  record Found(List<DocumentChunk> evidence, List<DocumentChunk> nearby, Optional<String> previousSummary,
      List<MentionContext.PriorMessage> prior, Optional<UUID> previousSummaryId) {
    /** Sin id del resumen anterior.
     * @param evidenceParam fragmentos que respaldan la pregunta
     * @param nearbyParam fragmentos cercanos
     * @param previousParam último resumen
     * @param priorParam mensajes previos */
    Found(List<DocumentChunk> evidenceParam, List<DocumentChunk> nearbyParam, Optional<String> previousParam,
        List<MentionContext.PriorMessage> priorParam) {
      this(evidenceParam, nearbyParam, previousParam, priorParam, Optional.empty());
    }
  }

  /** Instrucciones de un turno.
   * @param system instrucciones del sistema
   * @param extras bloques que van antes del resto del pedido, o vacío */
  record Prompts(String system, String extras) { }

  /** @param courseCohortId cohorte
   * @param student alumno autenticado
   * @return las fuentes propias listas; vacío si el cuaderno no está desplegado */
  Set<UUID> readySources(UUID courseCohortId, CallerIdentity student) {
    NotebookRuntime runtime = runtime();
    return runtime == null ? Set.of() : runtime.readySourceIds(courseCohortId, student);
  }

  /** @param personal si el curso usa la key propia del alumno
   * @param notebook si responde como el cuaderno del alumno
   * @return las etapas que se presupuestan: con key propia el modelo del
   *     agente no se presupuesta, y el cuaderno suma el clasificador de intención */
  static List<ModelFunction> stages(boolean personal, boolean notebook) {
    List<ModelFunction> stages = new ArrayList<>(List.of(ModelFunction.EMBEDDING));
    if (notebook) {
      stages.add(ModelFunction.MODERATOR);
    }
    if (!personal) {
      stages.add(ModelFunction.AGENT);
    }
    return List.copyOf(stages);
  }

  // Busca en las fuentes del curso y las propias, con el título del último
  // resumen sumado al pedido.
  /** @param courseCohortId cohorte
   * @param student alumno autenticado
   * @param request pedido del alumno
   * @param sources fuentes elegidas: del curso y propias
   * @param conversationId conversación; {@code null}, la de por defecto
   * @return lo encontrado, o vacío si el cuaderno no está desplegado */
  Optional<Found> retrieve(UUID courseCohortId, CallerIdentity student, String request, Sources sources,
      UUID conversationId) {
    NotebookRuntime runtime = runtime();
    if (runtime == null) {
      return Optional.empty();
    }
    // El historial se lee una vez: de él salen el resumen anterior y los
    // mensajes previos, ambos solo con lo que el alumno puede ver.
    var recent = AgentChatHistory.recent(chats,
        new AgentChatHistory.Owner(courseCohortId, student.delegatedUserId()), conversationId, CONTEXT_MESSAGES);
    Set<UUID> visible = new HashSet<>(sources.available());
    visible.addAll(runtime.readySourceIds(courseCohortId, student));
    Optional<AgentChatPort.Message> previousMessage = NotebookSummaries.previousMessage(recent, visible);
    Optional<String> previous = previousMessage.map(AgentChatPort.Message::content);
    var retrieved = runtime.retrieve(courseCohortId, student, NotebookSummaries.searchText(previous, request),
        sources.course(), sources.own());
    return Optional.of(new Found(retrieved.evidence(), retrieved.nearby(), previous,
        AgentChatHistory.prior(recent, visible), previousMessage.map(AgentChatPort.Message::id)));
  }

  /** @param course documentos del curso elegidos
   * @param own fuentes propias elegidas
   * @param available todo el material disponible del alumno: lo visible */
  record Sources(Set<UUID> course, Set<UUID> own, Set<UUID> available) { }

  /** Una pregunta que el alumno puede cancelar.
   * @param courseCohortId cohorte
   * @param learnerId alumno
   * @param key Idempotency-Key del turno */
  record Tracking(UUID courseCohortId, UUID learnerId, UUID key) { }

  /** Registra que la pregunta empieza, si el alumno la puede cancelar.
   * @param courseCohortId cohorte
   * @param student alumno autenticado
   * @param key Idempotency-Key del turno
   * @return el seguimiento, o {@code null} si el cuaderno no está desplegado */
  Tracking begin(UUID courseCohortId, CallerIdentity student, UUID key) {
    NotebookRuntime runtime = runtime();
    if (runtime == null) {
      return null;
    }
    runtime.beginTurn(courseCohortId, student, key);
    return new Tracking(courseCohortId, student.delegatedUserId(), key);
  }

  /** Corta el turno con un 409 si el alumno lo canceló.
   * @param tracking seguimiento, o {@code null} si no se puede cancelar */
  void checkpoint(Tracking tracking) {
    NotebookRuntime runtime = runtime();
    if (tracking != null && runtime != null) {
      runtime.checkpoint(tracking.courseCohortId(), tracking.learnerId(), tracking.key());
    }
  }

  /** Responde una sola vez: sin el gate de créditos, se toma la pregunta.
   * @param <T> respuesta
   * @param tracking seguimiento, o {@code null} si no hay clave del turno
   * @param lease plazo de la toma
   * @param body la respuesta
   * @return lo que respondió */
  <T> T exclusive(Tracking tracking, Duration lease, java.util.function.Supplier<T> body) {
    NotebookRuntime runtime = runtime();
    if (tracking == null || runtime == null) {
      return body.get();
    }
    runtime.claimTurn(tracking.courseCohortId(), tracking.learnerId(), tracking.key(), lease);
    try {
      return body.get();
    } catch (RuntimeException | Error failure) {
      runtime.releaseTurn(tracking.courseCohortId(), tracking.learnerId(), tracking.key());
      throw failure;
    }
  }

  /** @param tracking seguimiento, o {@code null} si no se puede cancelar
   * @return {@code false} si el alumno la canceló antes: no hay que guardarla */
  boolean complete(Tracking tracking) {
    NotebookRuntime runtime = runtime();
    return tracking == null || runtime == null
        || runtime.completeTurn(tracking.courseCohortId(), tracking.learnerId(), tracking.key());
  }

  /** Capa 4: un mensaje cortado no gasta pregunta, como los demás guardarraíles.
   * @param request pedido del alumno
   * @param timeout plazo del clasificador
   * @param foundMaterial si las fuentes elegidas trajeron algún fragmento
   * @return el aviso que reemplaza la respuesta, o vacío si sigue al modelo */
  Optional<String> cut(String request, Duration timeout, boolean foundMaterial) {
    return intentGate.cut(runtime(), request, timeout, foundMaterial);
  }

  /** @param notebook si responde como el cuaderno del alumno
   * @param courseCohortId cohorte
   * @param student alumno autenticado
   * @param conversationId conversación; {@code null}, la de por defecto
   * @param previousSummary último resumen, si lo hay
   * @return las instrucciones del cuaderno con el perfil, o las del chat */
  Prompts prompts(boolean notebook, UUID courseCohortId, CallerIdentity student, UUID conversationId,
      Optional<String> previousSummary) {
    return prompts(notebook, courseCohortId, student, conversationId, previousSummary, Optional.empty());
  }

  // - notebook: si responde como el cuaderno del alumno
  // - courseCohortId: cohorte; student: alumno autenticado
  // - conversationId: conversación; null, la de por defecto
  // - previousSummary: último resumen, si lo hay
  // - previousPlan: plan de ese resumen, si lo hay
  // - devuelve las instrucciones del cuaderno con el perfil, o las del chat
  Prompts prompts(boolean notebook, UUID courseCohortId, CallerIdentity student, UUID conversationId,
      Optional<String> previousSummary, Optional<SummaryPlan> previousPlan) {
    if (!notebook) {
      return new Prompts(AgentPromptBuilder.CHAT_SYSTEM_PROMPT, "");
    }
    TutorProfile profile = NotebookRuntime.tutorProfileOf(runtime(), courseCohortId, student, conversationId);
    return new Prompts(AgentPromptBuilder.notebookSystemPrompt(profile),
        TutorPersonality.preferences(profile) + NotebookSummaries.block(previousSummary)
            + SummaryPlanReply.block(previousPlan));
  }

  // El plan del resumen anterior, solo cuando responde el cuaderno.
  Optional<SummaryPlan> previousPlan(boolean notebook, UUID courseCohortId, CallerIdentity student,
      Optional<Found> found) {
    return notebook ? previousPlan(courseCohortId, student, found.flatMap(Found::previousSummaryId))
        : Optional.empty();
  }

  // El plan que queda atado a un resumen del cuaderno (SDD 22, F13); otra
  // respuesta no lleva plan.
  SummaryPlan planOf(boolean notebook, AgentReply.Kind kind, Optional<SummaryPlan> proposed, String body,
      Optional<SummaryPlan> previous) {
    return notebook && kind == AgentReply.Kind.SUMMARY
        ? SummaryPlanReply.resolve(proposed, body, previous).orElse(null) : null;
  }

  /** @param courseCohortId cohorte
   * @param student alumno autenticado
   * @param messageId resumen anterior, si lo hay
   * @return su plan, si lo tiene */
  Optional<SummaryPlan> previousPlan(UUID courseCohortId, CallerIdentity student, Optional<UUID> messageId) {
    NotebookRuntime runtime = runtime();
    if (runtime == null || messageId.isEmpty()) {
      return Optional.empty();
    }
    return runtime.summaryPlan(courseCohortId, student.delegatedUserId(), messageId.get());
  }

  /** Guarda el plan del resumen recién respondido.
   * @param courseCohortId cohorte
   * @param learnerId alumno
   * @param messageId resumen guardado
   * @param plan plan del resumen, o {@code null} si no tiene */
  void savePlan(UUID courseCohortId, UUID learnerId, UUID messageId, SummaryPlan plan) {
    NotebookRuntime runtime = runtime();
    if (runtime != null && plan != null && messageId != null) {
      runtime.saveSummaryPlan(courseCohortId, learnerId, messageId, plan);
    }
  }

  /** @param kind tipo de la respuesta
   * @param notebook si responde como el cuaderno del alumno
   * @return cuánto puede ocupar la respuesta */
  int budget(AgentReply.Kind kind, boolean notebook) {
    return NotebookSummaries.budget(kind, notebook, runtime());
  }

  /** @param body respuesta ya acotada
   * @param systemPrompt instrucciones con las que se generó
   * @param notebook si responde como el cuaderno del alumno
   * @return lo que se puede publicar, o vacío si repetía las instrucciones */
  Optional<String> review(String body, String systemPrompt, boolean notebook) {
    return notebook ? replyGuard.review(body, systemPrompt) : Optional.of(body);
  }

  /** @param courseCohortId cohorte
   * @param student alumno autenticado
   * @return la key del alumno con la que responde, o {@code null} si es la del curso */
  StudentKeyUse studentKey(UUID courseCohortId, CallerIdentity student) {
    NotebookRuntime runtime = runtime();
    return runtime == null ? null : runtime.studentKey(courseCohortId, student);
  }

  private NotebookRuntime runtime() {
    return runtimeProvider == null ? null : runtimeProvider.getIfAvailable();
  }
}
