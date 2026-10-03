package ar.edu.utn.frc.tup.piv.llm.shadow.infrastructure;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ConversationRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.MessageRepository;
import ar.edu.utn.frc.tup.piv.llm.shadow.application.ShadowSampleSource;
import ar.edu.utn.frc.tup.piv.llm.shadow.domain.ShadowRun;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import java.util.List;
import org.springframework.stereotype.Component;

/** Reproduce las conversaciones reales del tutor del curso (las más recientes
 * primero). No tienen nota humana. El {@code course_cohort_id} de la
 * conversación se toma como el curso de la corrida. Las conversaciones con
 * menos de dos mensajes se omiten: no hay intercambio que evaluar. */
@Component
public class TutorConversationShadowSource implements ShadowSampleSource {
  /** Mínimo de mensajes para que haya un intercambio real que evaluar. */
  private static final int MIN_MESSAGES_TO_EVALUATE = 2;
  /** Fuente de las conversaciones del curso a muestrear. */
  private final ConversationRepository conversations;
  /** Fuente de los mensajes de cada conversación muestreada. */
  private final MessageRepository messages;
  /** Usado para construir el transcript y el contexto del desafío como JSON. */
  private final ObjectMapper mapper;

  /** @param conversationsParam fuente de las conversaciones del curso
   * @param messagesParam fuente de los mensajes de cada conversación
   * @param mapperParam constructor de los nodos JSON del transcript/contexto */
  public TutorConversationShadowSource(
      ConversationRepository conversationsParam, MessageRepository messagesParam, ObjectMapper mapperParam) {
    this.conversations = conversationsParam;
    this.messages = messagesParam;
    this.mapper = mapperParam;
  }

  /** {@inheritDoc}. */
  @Override
  public ShadowRun.Source source() {
    return ShadowRun.Source.TUTOR_CONVERSATIONS;
  }

  /** {@inheritDoc}. */
  @Override
  public List<Sample> load(ShadowRun run) {
    return conversations.find(null, run.courseId()).stream()
        .map(
            conversation -> {
              var raw = messages.findByConversationId(conversation.id());
              var history =
                  raw.stream()
                      .filter(
                          m ->
                              !ar.edu.utn.frc.tup.piv.llm.domain.tutor.Message
                                  .ORIGEN_GUARDARRAIL_ENTRADA.equals(m.origen()))
                      .filter(
                          m ->
                              "alumno".equals(m.rol())
                                  || m.origen() == null
                                  || ar.edu.utn.frc.tup.piv.llm.domain.tutor.Message
                                      .ORIGEN_MODELO.equals(m.origen()))
                      .toList();
              if (history.size() < MIN_MESSAGES_TO_EVALUATE) {
                return null;
              }
              ArrayNode transcript = mapper.createArrayNode();
              int position = 0;
              for (var message : history) {
                transcript
                    .addObject()
                    .put("role", "alumno".equals(message.rol()) ? "STUDENT" : "TUTOR")
                    .put("content", message.contenido())
                    .put("position", position++);
              }
              var context = mapper.createObjectNode();
              context.put(
                  "statement",
                  conversation.challengeId() == null
                      ? conversation.titulo()
                      : "Desafío " + conversation.challengeId());
              return new Sample(conversation.id().toString(), transcript, context, null);
            })
        .filter(java.util.Objects::nonNull)
        .limit(run.sampleSize())
        .toList();
  }
}
