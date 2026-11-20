package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentChatConversationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentChatConversationPort.Conversation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentChatConversationPort.Owner;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

/** Conversaciones del cuaderno del alumno: todas son iguales y siempre tiene al
 * menos una. Sin conversación elegida se usa la de actividad más reciente. Una
 * ajena se trata como inexistente. */
@Service
public class NotebookConversationService {
  /** Título de la conversación que se crea cuando el alumno no tiene ninguna. */
  static final String NEW_TITLE = "Nueva conversación";

  /** Persistencia de las conversaciones. */
  private final AgentChatConversationPort conversations;
  /** Transacción del lock por dueño: dos pedidos a la vez no crean dos vacías. */
  private final TransactionOperations transactions;

  /** @param conversationsParam persistencia de las conversaciones
   * @param managerParam transacciones del datasource propio */
  @Autowired
  public NotebookConversationService(AgentChatConversationPort conversationsParam,
      PlatformTransactionManager managerParam) {
    this(conversationsParam, new TransactionTemplate(managerParam));
  }

  /** @param conversationsParam persistencia de las conversaciones */
  public NotebookConversationService(AgentChatConversationPort conversationsParam) {
    this(conversationsParam, TransactionOperations.withoutTransaction());
  }

  /** @param conversationsParam persistencia de las conversaciones
   * @param transactionsParam transacción del lock por dueño */
  NotebookConversationService(AgentChatConversationPort conversationsParam,
      TransactionOperations transactionsParam) {
    this.conversations = conversationsParam;
    this.transactions = transactionsParam;
  }

  /** @param courseCohortId curso
   * @param student alumno
   * @return sus conversaciones, la de actividad más reciente primero; nunca vacía */
  public List<Conversation> list(UUID courseCohortId, CallerIdentity student) {
    UUID learner = student.delegatedUserId();
    List<Conversation> all = conversations.list(courseCohortId, learner);
    if (all.isEmpty()) {
      adoptLoose(ensureOne(courseCohortId, learner).id(), courseCohortId, learner);
      return conversations.list(courseCohortId, learner);
    }
    adoptLoose(all.get(0).id(), courseCohortId, learner);
    return all;
  }

  /** @param courseCohortId curso
   * @param student alumno
   * @param conversationId conversación elegida, o {@code null}
   * @return esa conversación si es del alumno (404 si no), o la más reciente */
  public UUID resolve(UUID courseCohortId, CallerIdentity student, UUID conversationId) {
    if (conversationId != null) {
      requireOwned(courseCohortId, student, conversationId);
      return conversationId;
    }
    UUID learner = student.delegatedUserId();
    UUID recent = ensureOne(courseCohortId, learner).id();
    adoptLoose(recent, courseCohortId, learner);
    return recent;
  }

  /** @param courseCohortId curso
   * @param student alumno
   * @param title título de la conversación nueva
   * @return la conversación creada */
  public Conversation create(UUID courseCohortId, CallerIdentity student, String title) {
    return conversations.create(courseCohortId, student.delegatedUserId(), title.strip());
  }

  /** @param courseCohortId curso
   * @param student alumno
   * @param conversationId conversación
   * @param title título nuevo
   * @return la conversación renombrada */
  public Conversation rename(UUID courseCohortId, CallerIdentity student, UUID conversationId, String title) {
    return conversations.rename(conversationId, courseCohortId, student.delegatedUserId(), title.strip())
        .orElseThrow(NotebookConversationService::notFound);
  }

  /** @param courseCohortId curso
   * @param student alumno
   * @param conversationId conversación
   * @param pinned fijarla o quitarla de fijados
   * @return la conversación, con cuándo se fijó */
  public Conversation pin(UUID courseCohortId, CallerIdentity student, UUID conversationId, boolean pinned) {
    return conversations.pin(conversationId, new Owner(courseCohortId, student.delegatedUserId()), pinned)
        .orElseThrow(NotebookConversationService::notFound);
  }

  /** Borra la conversación con todos sus mensajes; si era la última, crea una
   * vacía para que el alumno siempre tenga una.
   * @param courseCohortId curso
   * @param student alumno
   * @param conversationId conversación */
  public void delete(UUID courseCohortId, CallerIdentity student, UUID conversationId) {
    UUID learner = student.delegatedUserId();
    transactions.executeWithoutResult(status -> {
      conversations.lockOwner(courseCohortId, learner);
      if (!conversations.delete(conversationId, courseCohortId, learner)) {
        throw notFound();
      }
      if (conversations.mostRecent(courseCohortId, learner).isEmpty()) {
        conversations.create(courseCohortId, learner, NEW_TITLE);
      }
    });
  }

  /** Corta con un 404 si la conversación no es del alumno en el curso.
   * @param courseCohortId curso
   * @param student alumno
   * @param conversationId conversación, o {@code null} si no se eligió ninguna */
  public void requireOwned(UUID courseCohortId, CallerIdentity student, UUID conversationId) {
    if (conversationId != null && !conversations.exists(conversationId, courseCohortId, student.delegatedUserId())) {
      throw notFound();
    }
  }

  // Sin lock ni transacción cuando ya tiene una (lo de siempre); solo si no
  // tiene ninguna toma el lock del dueño y vuelve a mirar antes de crearla.
  private Conversation ensureOne(UUID courseCohortId, UUID learner) {
    return conversations.mostRecent(courseCohortId, learner).orElseGet(() -> transactions.execute(status -> {
      conversations.lockOwner(courseCohortId, learner);
      return conversations.mostRecent(courseCohortId, learner)
          .orElseGet(() -> conversations.create(courseCohortId, learner, NEW_TITLE));
    }));
  }

  // TRANSITORIO: lo que una versión anterior a V300 dejó sin conversación
  // durante un deploy escalonado pasa a la más reciente, para que no quede
  // invisible. Retirar (aquí y en el puerto) cuando no queden versiones
  // anteriores desplegadas: mientras tanto son dos UPDATE por pedido sin
  // conversación, que no escriben nada si no hay filas sueltas.
  private void adoptLoose(UUID conversationId, UUID courseCohortId, UUID learner) {
    conversations.adoptLoose(conversationId, new Owner(courseCohortId, learner));
  }

  private static CodedException notFound() {
    return new CodedException(CatalogCodes.LLM_NOTEBOOK_SOURCE_NOT_FOUND, "Conversación no encontrada");
  }
}
