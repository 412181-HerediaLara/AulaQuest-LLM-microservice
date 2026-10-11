package ar.edu.utn.frc.tup.piv.llm.application;

import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Message;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.MessageRepository;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * Doble de prueba compartido en memoria para MessageRepository.
 */
public class InMemoryMessageRepository implements MessageRepository {
  private final List<Message> storage = new ArrayList<>();

  @Override
  public synchronized Message save(Message message) {
    storage.add(message);
    return message;
  }

  @Override
  public synchronized List<Message> findByConversationId(UUID conversationId) {
    return storage.stream()
        .filter(m -> m.conversationId().equals(conversationId))
        .sorted(Comparator.comparing(Message::timestamp))
        .toList();
  }

  @Override
  public synchronized List<Message> findByAttemptId(UUID attemptId) {
    return storage.stream()
        .filter(m -> m.attemptId() != null && m.attemptId().equals(attemptId))
        .sorted(Comparator.comparing(Message::timestamp))
        .toList();
  }
}