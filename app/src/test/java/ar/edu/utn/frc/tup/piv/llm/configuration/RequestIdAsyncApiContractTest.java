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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.yaml.snakeyaml.Yaml;

class RequestIdAsyncApiContractTest {

  @ParameterizedTest
  @MethodSource("requestIds")
  void agreedPrintableFormatsRemainCompatible(String requestId, boolean expected) throws IOException {
    Path contract = Path.of("docs/contracts/llm-service.asyncapi.yaml");
    if (!Files.exists(contract)) {
      contract = Path.of("../docs/contracts/llm-service.asyncapi.yaml");
    }
    Map<?, ?> document = new Yaml().load(Files.readString(contract));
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
