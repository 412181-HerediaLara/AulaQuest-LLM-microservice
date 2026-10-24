package ar.edu.utn.frc.tup.piv.llm.configuration;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.yaml.snakeyaml.Yaml;

class RequestIdAsyncApiContractTest {

  @Test
  void proposedCalibrationActivationEventsKeepTheirDurableIdsAndWireNames() throws IOException {
    Map<?, ?> document = loadContract();
    Map<?, ?> info = (Map<?, ?>) document.get("info");
    assertThat(info.get("version")).isEqualTo("9.12.0");

    Map<?, ?> channels = (Map<?, ?>) document.get("channels");
    Map<?, ?> llmEvents = (Map<?, ?>) channels.get("llm.events");
    Map<?, ?> messages = (Map<?, ?>) llmEvents.get("messages");
    assertThat(messages.containsKey("calibrationActivated")).isTrue();
    assertThat(messages.containsKey("calibrationSuspended")).isTrue();

    Map<?, ?> operations = (Map<?, ?>) document.get("operations");
    assertThat(((Map<?, ?>) operations.get("publishCalibrationActivated")).get("x-implementation-status"))
        .isEqualTo("implemented");
    assertThat(((Map<?, ?>) operations.get("publishCalibrationSuspended")).get("x-implementation-status"))
        .isEqualTo("implemented");

    Map<?, ?> components = (Map<?, ?>) document.get("components");
    Map<?, ?> schemas = (Map<?, ?>) components.get("schemas");
    Map<?, ?> activationProperties = payloadProperties(schemas, "CalibrationActivatedEvent");
    assertThat(activationProperties.containsKey("activation_id")).isTrue();
    assertThat(activationProperties.containsKey("course_id")).isTrue();
    assertThat(activationProperties.containsKey("scope")).isTrue();
    assertThat(activationProperties.containsKey("calibration_run_id")).isTrue();
    assertThat(activationProperties.containsKey("occurred_at")).isTrue();
    Map<?, ?> suspensionProperties = payloadProperties(schemas, "CalibrationSuspendedEvent");
    assertThat(suspensionProperties.containsKey("activation_id")).isTrue();
    assertThat(suspensionProperties.containsKey("course_id")).isTrue();
    assertThat(suspensionProperties.containsKey("scope")).isTrue();
    assertThat(suspensionProperties.containsKey("reason_code")).isTrue();
    assertThat(suspensionProperties.containsKey("occurred_at")).isTrue();

    assertThat(((Map<?, ?>) operations.get("publishCalibrationApproved")).get("x-implementation-status"))
        .isEqualTo("implemented");
    assertThat(((Map<?, ?>) operations.get("publishCalibrationOutOfTolerance")).get("x-implementation-status"))
        .isEqualTo("implemented");
    assertThat(((Map<?, ?>) operations.get("publishCalibrationApproved")).get("x-message-key"))
        .isEqualTo("course_id");

    Map<?, ?> resultProperties = payloadProperties(schemas, "CalibrationResultEvent");
    assertThat(resultProperties.containsKey("calibration_run_id")).isTrue();
    assertThat(resultProperties.containsKey("course_id")).isTrue();
    assertThat(resultProperties.containsKey("deviation_metric")).isTrue();
    assertThat(resultProperties.containsKey("dimension_deviations")).isTrue();
    assertThat(resultProperties.containsKey("occurred_at")).isTrue();

    assertThat(((Map<?, ?>) operations.get("publishCalibrationRunFailed")).get("x-implementation-status"))
        .isEqualTo("implemented");
    assertThat(((Map<?, ?>) operations.get("publishCalibrationRunFailed")).get("x-message-key"))
        .isEqualTo("course_id");
    assertThat(((Map<?, ?>) operations.get("publishLlmBudgetAlert")).get("x-message-key"))
        .isEqualTo("llm-budget");
    Map<?, ?> failedProperties = payloadProperties(schemas, "CalibrationRunFailedEvent");
    assertThat(failedProperties.containsKey("calibration_run_id")).isTrue();
    assertThat(failedProperties.containsKey("run_id")).isFalse();
    assertThat(failedProperties.containsKey("course_id")).isTrue();
    assertThat(failedProperties.containsKey("reason")).isTrue();
    assertThat(failedProperties.containsKey("failed_at")).isTrue();
    Map<?, ?> budgetProperties = payloadProperties(schemas, "LlmBudgetAlertEvent");
    assertThat(budgetProperties.containsKey("percentage")).isTrue();
    assertThat(budgetProperties.containsKey("threshold")).isTrue();
    assertThat(budgetProperties.containsKey("remaining_usd")).isTrue();
    assertThat(budgetProperties.containsKey("monthly_cap_usd")).isTrue();
    assertThat(budgetProperties.containsKey("date")).isTrue();
  }

  @ParameterizedTest
  @MethodSource("requestIds")
  void agreedPrintableFormatsRemainCompatible(String requestId, boolean expected) throws IOException {
    Map<?, ?> document = loadContract();
    Map<?, ?> components = (Map<?, ?>) document.get("components");
    Map<?, ?> schemas = (Map<?, ?>) components.get("schemas");
    Map<?, ?> headers = (Map<?, ?>) schemas.get("MessageHeaders");
    Map<?, ?> properties = (Map<?, ?>) headers.get("properties");
    Map<?, ?> requestIdSchema = (Map<?, ?>) properties.get("X-Request-Id");
    int minimum = ((Number) requestIdSchema.get("minLength")).intValue();
    int maximum = ((Number) requestIdSchema.get("maxLength")).intValue();

    assertThat(requestIdSchema.get("type")).isEqualTo("string");
    assertThat(((List<?>) headers.get("required")).contains("X-Request-Id")).isTrue();
    Pattern pattern = Pattern.compile((String) requestIdSchema.get("pattern"));
    assertThat(
            requestId.length() >= minimum
                && requestId.length() <= maximum
                && pattern.matcher(requestId).find())
        .isEqualTo(expected);
    assertThat(TraceContext.isValidRequestId(requestId)).isEqualTo(expected);
  }

  private static Map<?, ?> loadContract() throws IOException {
    Path contract = Path.of("docs/contracts/llm-service.asyncapi.yaml");
    if (!Files.exists(contract)) {
      contract = Path.of("../docs/contracts/llm-service.asyncapi.yaml");
    }
    return new Yaml().load(Files.readString(contract));
  }

  private static Map<?, ?> payloadProperties(Map<?, ?> schemas, String eventSchemaName) {
    Map<?, ?> eventSchema = (Map<?, ?>) schemas.get(eventSchemaName);
    List<?> allOf = (List<?>) eventSchema.get("allOf");
    Map<?, ?> event = (Map<?, ?>) allOf.get(1);
    Map<?, ?> properties = (Map<?, ?>) event.get("properties");
    Map<?, ?> payload = (Map<?, ?>) properties.get("payload");
    return (Map<?, ?>) payload.get("properties");
  }

  static Stream<Arguments> requestIds() {
    Stream<Arguments> printable = Stream.of(
        Arguments.of("req.alpha_123-9", true),
        Arguments.of("550e8400-e29b-41d4-a716-446655440000", true),
        Arguments.of("nombre.apellido", true),
        Arguments.of("123456", true),
        Arguments.of("x".repeat(200), true),
        Arguments.of("x".repeat(201), false),
        Arguments.of("", false),
        Arguments.of("curso:123", true),
        Arguments.of("intento/123", true),
        Arguments.of("pedido 123", true),
        Arguments.of("ana@alumno.edu", true),
        Arguments.of(" req-1", true),
        Arguments.of("req-1 ", true),
        Arguments.of("petición-1", true),
        Arguments.of("课程-1", true),
        Arguments.of("pedido-😀", true));
    Stream<Arguments> forbidden = IntStream.concat(
            IntStream.concat(IntStream.rangeClosed(0, 31), IntStream.rangeClosed(127, 159)),
            IntStream.of(0x2028, 0x2029))
        .mapToObj(codePoint -> String.valueOf((char) codePoint))
        .flatMap(control -> Stream.of(
            Arguments.of(control + "req-1", false),
            Arguments.of("req" + control + "-1", false),
            Arguments.of("req-1" + control, false)));
    return Stream.concat(printable, forbidden);
  }
}
