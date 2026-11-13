package ar.edu.utn.frc.tup.piv.llm.application.service.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.Assistance;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ChatMessage;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** The 422 of a step request tells "too many messages" apart from "too large"
 * and from "does not end in a turn"; 200 messages fit the default caps. */
class AssistantRequestsTest {
  private static final int MESSAGE_CAP = 3;

  private static AssistantSettings settings() {
    var settings = new AssistantSettings();
    settings.setMaxMessages(MESSAGE_CAP);
    settings.setMaxRequestChars(100);
    return settings;
  }

  private static AssistantStepService.Command command(List<ChatMessage> messages) {
    return command(Assistance.SOCRATIC_TUTOR, messages);
  }

  private static AssistantStepService.Command command(Assistance assistance, List<ChatMessage> messages) {
    return new AssistantStepService.Command(UUID.randomUUID(), assistance, messages, List.of(),
        null, new AssistantStepService.AttemptContext(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
            "PRACTICE", "java"), "es");
  }

  private static Map<String, Object> onlyError(CodedException failure) {
    assertThat(failure.httpStatus()).isEqualTo(422);
    assertThat(failure.errors()).hasSize(1);
    return failure.errors().get(0);
  }

  @Test
  void tooManyMessagesIsReportedAsTooLongWithTheLimitAndTheCount() {
    var messages = new ArrayList<ChatMessage>();
    for (int index = 0; index <= MESSAGE_CAP; index++) {
      messages.add(ChatMessage.user("m" + index));
    }
    assertThatThrownBy(() -> AssistantRequests.validate(command(messages), settings()))
        .isInstanceOfSatisfying(CodedException.class, failure -> {
          var error = onlyError(failure);
          assertThat(error).containsEntry("field", "messages")
              .containsEntry("code", CatalogCodes.VALIDATION_TOO_LONG)
              .containsEntry("params", Map.of("max", MESSAGE_CAP, "count", MESSAGE_CAP + 1));
          assertThat(failure.getMessage()).contains("máximo de 3 mensajes");
        });
  }

  @Test
  void aRequestThatIsTooLargeKeepsItsOwnDetails() {
    var messages = List.of(ChatMessage.user("x".repeat(101)));
    assertThatThrownBy(() -> AssistantRequests.validate(command(messages), settings()))
        .isInstanceOfSatisfying(CodedException.class, failure -> {
          var error = onlyError(failure);
          assertThat(error).containsEntry("code", CatalogCodes.VALIDATION_INVALID_VALUE)
              .containsEntry("params", Map.of("max_chars", 100, "chars", 101));
          assertThat(failure.getMessage()).contains("tamaño máximo");
        });
  }

  @Test
  void aConversationNotEndingInATurnKeepsTheOriginalMessage() {
    var messages = List.of(ChatMessage.user("hi"), ChatMessage.assistant("hello"));
    assertThatThrownBy(() -> AssistantRequests.validate(command(messages), settings()))
        .isInstanceOfSatisfying(CodedException.class, failure -> {
          assertThat(onlyError(failure)).containsEntry("code", CatalogCodes.VALIDATION_INVALID_VALUE)
              .containsEntry("params", Map.of("max", MESSAGE_CAP));
          assertThat(failure.getMessage()).contains("debe terminar");
        });
  }

  @ParameterizedTest
  @EnumSource(value = Assistance.class, names = {"ASSISTED", "AGENT", "SOCRATIC_TUTOR"})
  void messageCountLimitIsEnforcedForEachAssistanceLevel(Assistance assistance) {
    var messages = new ArrayList<ChatMessage>();
    for (int index = 0; index < 199; index++) {
      messages.add(index % 2 == 0 ? ChatMessage.user("q") : ChatMessage.assistant("a"));
    }
    messages.add(ChatMessage.user("last"));
    var settings = new AssistantSettings();
    settings.setMaxMessages(200);
    settings.setMaxRequestChars(200_000);
    settings.setAssistedMaxMessages(200);
    settings.setAssistedMaxRequestChars(200_000);
    settings.setAgentMaxMessages(200);
    settings.setAgentMaxRequestChars(200_000);
    assertThatCode(() -> AssistantRequests.validate(command(assistance, messages), settings))
        .doesNotThrowAnyException();

    messages.add(ChatMessage.user("extra"));
    assertThatThrownBy(() -> AssistantRequests.validate(command(assistance, messages), settings))
        .isInstanceOfSatisfying(CodedException.class, failure -> {
          assertThat(onlyError(failure)).containsEntry("field", "messages")
              .containsEntry("code", CatalogCodes.VALIDATION_TOO_LONG)
              .containsEntry("params", Map.of("max", 200, "count", 201));
        });
  }
}
