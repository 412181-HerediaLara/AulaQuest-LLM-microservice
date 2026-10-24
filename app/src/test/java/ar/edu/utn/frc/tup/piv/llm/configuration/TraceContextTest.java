package ar.edu.utn.frc.tup.piv.llm.configuration;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;

class TraceContextTest {
  private static final String PARENT = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

  @Test
  void restoresPreviousWorkerContextWithoutLeakingTheCurrentRequest() {
    Map<String, String> callerContext = MDC.getCopyOfContextMap();
    try {
      MDC.put("request_id", "request-before");
      MDC.put("trace_id", "trace-before");
      Map<String, String> previous = MDC.getCopyOfContextMap();
      MDC.put("request_id", "request-worker");
      MDC.put("temporary", "worker-only");

      TraceContext.restoreMdc(previous);

      assertThat(MDC.getCopyOfContextMap()).containsExactlyInAnyOrderEntriesOf(previous);
    } finally {
      TraceContext.restoreMdc(callerContext);
    }
  }

  @Test
  void clearsWorkerContextWhenCallerHadNoMdc() {
    Map<String, String> callerContext = MDC.getCopyOfContextMap();
    try {
      MDC.put("request_id", "request-worker");
      TraceContext.restoreMdc(null);
      assertThat(MDC.getCopyOfContextMap()).isNull();
    } finally {
      TraceContext.restoreMdc(callerContext);
    }
  }

  @Test
  void aWellFormedW3cTraceparentIsValid() {
    assertThat(TraceContext.isValidTraceparent(PARENT)).isTrue();
    assertThat(
            TraceContext.isValidTraceparent(
                "01-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-00"))
        .isTrue();
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(
      strings = {
        "",
        "4bf92f3577b34da6a3ce929d0e0e4736",
        "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7",
        "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01-extra",
        "00-4BF92F3577B34DA6A3CE929D0E0E4736-00F067AA0BA902B7-01",
        "ff-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01",
        "00-00000000000000000000000000000000-00f067aa0ba902b7-01",
        "00-4bf92f3577b34da6a3ce929d0e0e4736-0000000000000000-01"
      })
  void malformedOrNullIdsAreInvalid(String traceparent) {
    assertThat(TraceContext.isValidTraceparent(traceparent)).isFalse();
  }

  @Test
  void aChildKeepsTheTraceIdAndFlagsWithANewParentId() {
    String child = TraceContext.childOf(PARENT);

    assertThat(TraceContext.isValidTraceparent(child)).isTrue();
    assertThat(child).matches("00-4bf92f3577b34da6a3ce929d0e0e4736-[0-9a-f]{16}-01");
    assertThat(child).isNotEqualTo(PARENT);
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"tp-1", "4bf92f3577b34da6a3ce929d0e0e4736"})
  void withoutAValidParentTheChildIsANewSampledRoot(String parent) {
    String child = TraceContext.childOf(parent);

    assertThat(TraceContext.isValidTraceparent(child)).isTrue();
    assertThat(child).startsWith("00-").endsWith("-01");
  }

  @Test
  void everyRootIsValidAndDistinct() {
    assertThat(TraceContext.newRoot()).isNotEqualTo(TraceContext.newRoot());
    assertThat(TraceContext.isValidTraceparent(TraceContext.newRoot())).isTrue();
  }

  @Test
  void aRequestIdMustBeNonBlankAndFitTheColumn() {
    assertThat(TraceContext.isValidRequestId("req-1")).isTrue();
    assertThat(TraceContext.isValidRequestId("x".repeat(TraceContext.MAX_REQUEST_ID_LENGTH)))
        .isTrue();
    assertThat(TraceContext.isValidRequestId(null)).isFalse();
    assertThat(TraceContext.isValidRequestId(" ")).isFalse();
    assertThat(TraceContext.isValidRequestId("x".repeat(TraceContext.MAX_REQUEST_ID_LENGTH + 1)))
        .isFalse();
  }

  @ParameterizedTest
  @ValueSource(strings = {"req-1", "ABC_xyz.012-9", "550e8400-e29b-41d4-a716-446655440000",
      "intento/123", "curso:123", "req 1", " req-1", "req-1 ", "ana@alumno.edu", "petición-1"})
  void printableRequestIdsDoNotRequireAnAlphabet(String requestId) {
    assertThat(TraceContext.isValidRequestId(requestId)).isTrue();
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "req\n1", "req\r1", "req\t1", "req\u00001", "req\u007f1",
      "req\u00851", "req\u009f1", "req\u20281", "req\u20291", "req-1\n"})
  void controlsAndLineSeparatorsAreNotRequestIds(String requestId) {
    assertThat(TraceContext.isValidRequestId(requestId)).isFalse();
  }
}
