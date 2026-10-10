package ar.edu.utn.frc.tup.piv.llm.application;

import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Conversation;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.ConversationRepository;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Doble de prueba compartido en memoria para ConversationRepository.
 */
public class InMemoryConversationRepository implements ConversationRepository {
  private final Map<UUID, Conversation> storage = new ConcurrentHashMap<>();

  @Override
  public Conversation save(Conversation conversation) {
    storage.put(conversation.id(), conversation);
    return conversation;
  }

  @Override
  public Optional<Conversation> findById(UUID id) {
    return Optional.ofNullable(storage.get(id));
  }

  @Override
  public List<Conversation> find(UUID learnerId, UUID courseCohortId, UUID challengeId) {
    return storage.values().stream()
        .filter(c -> learnerId == null || c.learnerId().equals(learnerId))
        .filter(c -> courseCohortId == null || c.courseCohortId().equals(courseCohortId))
        .filter(c -> challengeId == null || (c.challengeId() != null && c.challengeId().equals(challengeId)))
        .sorted(Comparator.comparing(Conversation::createdAt).reversed())
        .toList();
  }

  public List<Conversation> findAll() {
    return new ArrayList<>(storage.values());
  }
}