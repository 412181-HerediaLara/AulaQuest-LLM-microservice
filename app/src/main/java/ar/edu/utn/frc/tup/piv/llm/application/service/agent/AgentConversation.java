package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Arma la respuesta del agente conversacional: el prompt con el material,
 * la etiqueta que dice de dónde sale lo que contesta y el control de largo
 * antes de publicar. La cuota, la moderación y el registro quedan en
 * {@link AgentMentionService}. */
final class AgentConversation {
  /** Fragmentos cercanos que lee el modelo cuando no hay respaldo. */
  private static final int NEARBY_MAX = 3;
  /** Registro de diagnóstico; nunca incluye el texto de la mención. */
  private static final Logger LOG = LoggerFactory.getLogger(AgentConversation.class);

  private AgentConversation() { }

  /** Invocación al modelo de la mención, ya atribuida y sin auto-menciones. */
  @FunctionalInterface
  interface Model {
    /** @param systemPrompt instrucciones
     * @param userPrompt prompt de usuario
     * @return el texto del modelo, vacío si no dijo nada */
    String generate(String systemPrompt, String userPrompt);
  }

  /** @param text lo que se publica, aviso incluido
   * @param citations fuentes: solo las del material, si la respuesta sale de él
   * @param kind de dónde sale la respuesta */
  record Reply(String text, List<AgentMentionService.Citation> citations, AgentReply.Kind kind) {
    // Copia defensivamente las citas.
    Reply {
      citations = List.copyOf(citations);
    }
  }

  /** @param model invocación al modelo
   * @param request mención
   * @param evidence fragmentos que respaldan la mención (vacía sin respaldo)
   * @param nearby fragmentos cercanos que no alcanzaron el respaldo
   * @param metrics métricas de las citas
   * @return la respuesta para moderar, o vacía si el modelo no dijo nada */
  static Optional<Reply> reply(Model model, AgentMentionService.Request request,
      List<DocumentChunk> evidence, List<DocumentChunk> nearby, AgentMentionMetrics metrics) {
    boolean supported = !evidence.isEmpty();
    // Lo que no llegó al umbral también se le da a leer al modelo: si lo usa,
    // la respuesta lleva las citas de ese material.
    List<DocumentChunk> material = supported ? evidence : nearby.stream().limit(NEARBY_MAX).toList();
    String userPrompt = AgentPromptBuilder.conversationalUserPrompt(
        material, supported, request.context().background(), request.text());
    AgentReply.Parsed parsed = AgentReply.parse(
        model.generate(AgentPromptBuilder.CONVERSATIONAL_SYSTEM_PROMPT, userPrompt), supported,
        !material.isEmpty());
    if (parsed.text().isBlank()) {
      return Optional.empty();
    }
    String body = fit(model, parsed.text(),
        AgentReply.bodyBudget(parsed.kind(), AgentMentionLimits.ANSWER_MAX_CHARS));
    List<AgentMentionService.Citation> citations = parsed.kind() == AgentReply.Kind.MATERIAL
        ? AgentCitationBuilder.build(material, request.text(), metrics)
        : List.of();
    return Optional.of(new Reply(AgentReply.publishable(parsed.kind(), body), citations, parsed.kind()));
  }

  /** Controla el largo antes de publicar: si la respuesta no entra, le pide al
   * modelo que la condense y solo si igual no entra la corta en una oración.
   * @param model invocación al modelo
   * @param reply respuesta del modelo, sin etiquetas
   * @param maxChars largo máximo
   * @return la respuesta dentro del largo */
  static String fit(Model model, String reply, int maxChars) {
    if (reply.length() <= maxChars) {
      return reply;
    }
    String generated;
    try {
      generated = model.generate(
          AgentPromptBuilder.condenseSystemPrompt(maxChars),
          AgentPromptBuilder.condenseUserPrompt(reply));
    } catch (RuntimeException exception) {
      LOG.warn("No se pudo condensar la respuesta del agente: {}.",
          exception.getClass().getSimpleName());
      return AgentAnswerLength.shorten(reply, maxChars);
    }
    String condensed = AgentReply.clean(generated);
    LOG.info("Respuesta del agente de {} caracteres condensada a {} (máximo {}).",
        reply.length(), condensed.length(), maxChars);
    return AgentAnswerLength.shorten(condensed.isBlank() ? reply : condensed, maxChars);
  }
}
