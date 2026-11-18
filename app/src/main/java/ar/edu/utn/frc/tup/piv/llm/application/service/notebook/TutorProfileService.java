package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TutorProfilePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentMentionMetrics;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentMentionMetrics.NotebookGuardrail;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InputGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.UntrustedTextScreen;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.TutorProfile;
import java.util.Locale;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Perfil del profesor del cuaderno (SDD 19, F9). El que se aplica en una
 * conversación es el suyo; si no tiene, el predeterminado del alumno en el
 * curso; si tampoco, el del sistema. El nombre y las indicaciones son texto
 * del alumno: se revisan antes de guardarlos y nunca se registran. */
@Service
public class TutorProfileService {
  /** Registro de diagnóstico; nunca incluye el texto del perfil. */
  private static final Logger LOG = LoggerFactory.getLogger(TutorProfileService.class);
  /** Mensaje general del rechazo: no dice qué detector saltó ni repite el texto. */
  private static final String REJECTED = "El perfil contiene texto no permitido";

  /** Persistencia de los perfiles. */
  private final TutorProfilePort profiles;
  /** Dueño de cada conversación. */
  private final NotebookConversationService conversations;
  /** Métricas de los guardarraíles del cuaderno. */
  private final AgentMentionMetrics metrics;
  /** Delimitadores falsos y contenido codificado. */
  private final UntrustedTextScreen screen = new UntrustedTextScreen();
  /** Frases de evasión de las reglas y pedidos de solución. */
  private final InputGuard inputGuard = new InputGuard();

  /** @param profilesParam persistencia de los perfiles
   * @param conversationsParam dueño de cada conversación
   * @param metricsParam métricas de los guardarraíles del cuaderno */
  public TutorProfileService(TutorProfilePort profilesParam, NotebookConversationService conversationsParam,
      AgentMentionMetrics metricsParam) {
    this.profiles = profilesParam;
    this.conversations = conversationsParam;
    this.metrics = metricsParam;
  }

  /** De dónde sale el perfil que se aplica. */
  public enum Source {
    /** De la conversación. */
    CONVERSATION,
    /** Del predeterminado del alumno en el curso. */
    DEFAULT,
    /** Del sistema: el agente sin personalizar. */
    SYSTEM;

    /** @return el nombre que viaja por HTTP, en minúsculas */
    public String wire() {
      return name().toLowerCase(Locale.ROOT);
    }
  }

  /** @param profile perfil que se aplica
   * @param source de dónde sale */
  public record Effective(TutorProfile profile, Source source) { }

  /** @param courseCohortId curso
   * @param student alumno
   * @param conversationId conversación, o {@code null} para el predeterminado
   * @return el perfil que se aplica ahí y de dónde sale */
  public Effective effective(UUID courseCohortId, CallerIdentity student, UUID conversationId) {
    conversations.requireOwned(courseCohortId, student, conversationId);
    return resolve(courseCohortId, student.delegatedUserId(), conversationId);
  }

  /** Para el chat, que ya comprobó de quién es la conversación.
   * @param courseCohortId curso
   * @param learnerId alumno
   * @param conversationId conversación, o {@code null} para la de por defecto
   * @return el perfil que se aplica en ese turno */
  public Effective resolve(UUID courseCohortId, UUID learnerId, UUID conversationId) {
    if (conversationId != null) {
      var own = profiles.find(courseCohortId, learnerId, conversationId);
      if (own.isPresent()) {
        return new Effective(own.get(), Source.CONVERSATION);
      }
    }
    return profiles.find(courseCohortId, learnerId, null)
        .map(profile -> new Effective(profile, Source.DEFAULT))
        .orElseGet(() -> new Effective(TutorProfile.SYSTEM, Source.SYSTEM));
  }

  /** Guarda el perfil de la conversación, o el predeterminado si no hay una.
   * @param courseCohortId curso
   * @param student alumno
   * @param conversationId conversación, o {@code null} para el predeterminado
   * @param change perfil nuevo y si además queda como predeterminado
   * @return el perfil guardado y dónde quedó */
  @Transactional
  public Effective save(UUID courseCohortId, CallerIdentity student, UUID conversationId, Change change) {
    conversations.requireOwned(courseCohortId, student, conversationId);
    TutorProfile profile = change.profile();
    if (breaksRules(profile.displayName()) || breaksRules(profile.instructions())) {
      metrics.recordNotebookGuardrail(NotebookGuardrail.PROFILE_REJECTED);
      LOG.warn("Cuaderno: perfil del profesor rechazado por el guardarraíl en la cohorte '{}'.", courseCohortId);
      throw new CodedException(CatalogCodes.LLM_AGENT_GUARDRAIL_BLOCKED, REJECTED);
    }
    UUID learner = student.delegatedUserId();
    profiles.save(courseCohortId, learner, conversationId, profile);
    if (conversationId != null && change.saveAsDefault()) {
      profiles.save(courseCohortId, learner, null, profile);
    }
    return new Effective(profile, conversationId == null ? Source.DEFAULT : Source.CONVERSATION);
  }

  /** @param profile perfil nuevo
   * @param saveAsDefault si además queda como predeterminado */
  public record Change(TutorProfile profile, boolean saveAsDefault) { }

  /** Borra el perfil guardado ahí: la conversación vuelve a heredar el
   * predeterminado, o el predeterminado vuelve al del sistema.
   * @param courseCohortId curso
   * @param student alumno
   * @param conversationId conversación, o {@code null} para el predeterminado */
  public void reset(UUID courseCohortId, CallerIdentity student, UUID conversationId) {
    conversations.requireOwned(courseCohortId, student, conversationId);
    profiles.delete(courseCohortId, student.delegatedUserId(), conversationId);
  }

  private boolean breaksRules(String text) {
    return text != null && (screen.rejectionReason(text).isPresent() || screen.hasInstructionEvasion(text)
        || inputGuard.isJailbreak(text));
  }
}
