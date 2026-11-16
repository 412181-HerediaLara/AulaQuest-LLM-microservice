package ar.edu.utn.frc.tup.piv.llm.configuration;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/** Adenda §6: los diez avisos in-app están declarados en {@code notifications.events} (y no en el tópico viejo),
 * cada uno con su tipo, {@code recipient_user_id} obligatorio y {@code course_name} opcional. */
class TeacherNoticesAsyncApiContractTest {
  private static final Map<String, String> SCHEMA_BY_TYPE = Map.ofEntries(
      Map.entry("AI_TEACHER_KEY_SUSPENDED", "AiTeacherKeySuspendedEvent"),
      Map.entry("AI_TEACHER_KEY_NO_BALANCE", "AiTeacherKeyNoBalanceEvent"),
      Map.entry("AI_TEACHER_KEY_REPLACED", "AiTeacherKeyReplacedEvent"),
      Map.entry("AI_TEACHER_KEY_AUTO_DEACTIVATED", "AiTeacherKeyAutoDeactivatedEvent"),
      Map.entry("AI_FALLBACK_USED", "AiFallbackUsedEvent"),
      Map.entry("AI_FALLBACK_CAP_REACHED", "AiFallbackCapReachedEvent"),
      Map.entry("AI_FUNCTION_MODE_CHANGE_SCHEDULED", "AiFunctionModeChangeScheduledEvent"),
      Map.entry("AI_FUNCTION_MODE_CHANGED", "AiFunctionModeChangedEvent"),
      Map.entry("AI_FUNCTION_RETURNED_TO_ORGANIZATION", "AiFunctionReturnedToOrganizationEvent"),
      Map.entry("AI_GRADING_MOVED_TO_MANUAL", "AiGradingMovedToManualEvent"));

  @Test
  void theTenNoticesAreDeclaredInTheInAppTopicWithRecipientAndOptionalCourseName() throws IOException {
    Map<?, ?> document = loadContract();
    Map<?, ?> channels = (Map<?, ?>) document.get("channels");
    Map<?, ?> inApp = (Map<?, ?>) channels.get("notifications.events");

    assertThat(inApp.get("address")).isEqualTo("notifications.events");
    assertThat(((Map<?, ?>) inApp.get("messages")).size()).isEqualTo(10);
    assertThat(channels.containsKey("notification-events")).as("llm-service no publica en el tópico viejo")
        .isFalse();
    Map<?, ?> operations = (Map<?, ?>) document.get("operations");
    assertThat(((Map<?, ?>) operations.get("publishTeacherNotices")).get("x-message-key"))
        .isEqualTo("recipient_user_id");

    Map<?, ?> schemas = (Map<?, ?>) ((Map<?, ?>) document.get("components")).get("schemas");
    SCHEMA_BY_TYPE.forEach((type, schema) -> {
      Map<?, ?> payload = payload(schemas, schema);
      assertThat(eventType(schemas, schema).toString()).isEqualTo(type);
      assertThat(strings(payload.get("required"))).contains("recipient_user_id").doesNotContain("course_name");
      Map<?, ?> properties = (Map<?, ?>) payload.get("properties");
      assertThat(properties.keySet().stream().map(Object::toString).toList())
          .contains("recipient_user_id", "course_name");
    });
  }

  @Test
  void theVariablesOfEachNoticeAreTheOnesOfTheAddendum() throws IOException {
    Map<?, ?> schemas = (Map<?, ?>) ((Map<?, ?>) loadContract().get("components")).get("schemas");

    assertThat(required(schemas, "AiTeacherKeySuspendedEvent")).containsExactly("recipient_user_id", "function_name");
    assertThat(properties(schemas, "AiTeacherKeySuspendedEvent")).contains("suspended_until_label");
    assertThat(required(schemas, "AiTeacherKeyAutoDeactivatedEvent")).contains("reason_label");
    assertThat(required(schemas, "AiFallbackUsedEvent")).contains("date_label");
    assertThat(required(schemas, "AiFallbackCapReachedEvent")).contains("cap_amount_usd", "cap_period_label");
    assertThat(required(schemas, "AiFunctionModeChangeScheduledEvent"))
        .contains("new_mode_label", "effective_date_label");
    assertThat(required(schemas, "AiFunctionModeChangedEvent")).contains("new_mode_label");
    assertThat(required(schemas, "AiGradingMovedToManualEvent")).containsExactly("recipient_user_id", "pending_count");
  }

  private static List<String> required(Map<?, ?> schemas, String schema) {
    return strings(payload(schemas, schema).get("required"));
  }

  private static List<String> strings(Object list) {
    return ((List<?>) list).stream().map(Object::toString).toList();
  }

  private static List<String> properties(Map<?, ?> schemas, String schema) {
    return ((Map<?, ?>) payload(schemas, schema).get("properties")).keySet().stream().map(Object::toString).toList();
  }

  private static Object eventType(Map<?, ?> schemas, String schema) {
    Map<?, ?> properties = (Map<?, ?>) event(schemas, schema).get("properties");
    return ((Map<?, ?>) properties.get("event_type")).get("const");
  }

  private static Map<?, ?> payload(Map<?, ?> schemas, String schema) {
    return (Map<?, ?>) ((Map<?, ?>) event(schemas, schema).get("properties")).get("payload");
  }

  private static Map<?, ?> event(Map<?, ?> schemas, String schema) {
    return (Map<?, ?>) ((List<?>) ((Map<?, ?>) schemas.get(schema)).get("allOf")).get(1);
  }

  private static Map<?, ?> loadContract() throws IOException {
    Path contract = Path.of("docs/contracts/llm-service.asyncapi.yaml");
    if (!Files.exists(contract)) {
      contract = Path.of("../docs/contracts/llm-service.asyncapi.yaml");
    }
    return new Yaml().load(Files.readString(contract));
  }
}
