package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpManualChunkRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpChatSession;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualChunk;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import org.springframework.stereotype.Component;

/**
 * Resuelve lo que no es una consulta al manual: la cortesía y lo que la
 * conversación dejó pendiente (seguir con una respuesta larga o elegir una
 * de las opciones ofrecidas).
 */
@Component
public class HelpPendingResolver {

  /** Repositorio de fragmentos. */
  private final HelpManualChunkRepositoryPort chunkRepository;

  // Resto de una respuesta larga, o bloques de la funcionalidad elegida.
  record Resolved(String continuation, List<HelpManualChunk> blocks, HelpBlockType intent) {
  }

  /**
   * @param chunkRepositoryParam repositorio de fragmentos
   */
  public HelpPendingResolver(HelpManualChunkRepositoryPort chunkRepositoryParam) {
    this.chunkRepository = chunkRepositoryParam;
  }

  /**
   * @param message mensaje de la persona
   * @return respuesta de cortesía si es solo un saludo, gracias o despedida
   */
  Optional<String> courtesy(String message) {
    return HelpConversationCues.smallTalk(message);
  }

  /**
   * @param message mensaje de la persona
   * @param session sesión con lo pendiente
   * @return lo que se resuelve, o vacío si el mensaje es una pregunta nueva
   */
  Optional<Resolved> resolve(String message, HelpChatSession session) {
    if (session.pendingContinuation() != null && HelpConversationCues.wantsMore(message)) {
      return Optional.of(new Resolved(session.pendingContinuation(), List.of(), null));
    }
    if (session.pendingOptions() == null) {
      return Optional.empty();
    }
    // «12.1,12.2|PROCEDIMIENTO»: opciones y, si la hubo, la intención
    // de la pregunta original.
    String[] parts = session.pendingOptions().split("\\|", 2);
    HelpBlockType intent = parts.length > 1 ? HelpBlockType.fromName(parts[1]).orElse(null) : null;
    String[] numbers = parts[0].split(",");
    List<List<HelpManualChunk>> offered = Arrays.stream(numbers)
        .map(number -> chunkRepository.findFeatureBlocks(session.audience(), session.organizationId(), number))
        .toList();
    // Si una opción ya no existe, las posiciones que vio la persona no valen.
    if (offered.stream().anyMatch(List::isEmpty)) {
      return Optional.empty();
    }
    List<String> titles = offered.stream().map(blocks -> blocks.get(0).section().featureTitle()).toList();
    OptionalInt chosen = HelpOptionPicker.pickOption(message, titles);
    return chosen.isPresent() ? Optional.of(new Resolved(null, offered.get(chosen.getAsInt()), intent)) : Optional.empty();
  }
}
