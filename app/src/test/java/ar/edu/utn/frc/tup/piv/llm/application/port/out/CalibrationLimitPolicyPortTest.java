package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationLimitPolicyPort.Limits;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationLimitPolicyPort.LimitPolicy;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

/** Pins the request-derived validation failures of the calibration limit records. */
class CalibrationLimitPolicyPortTest {
  private static final Limits OK = new Limits(1, 1L, 1L, 1, 1);

  @Test
  void aNegativeLimitIsRejectedAsAnOutOfRangeField() {
    assertThatThrownBy(() -> new Limits(-1, null, null, null, null))
        .satisfies(error -> assertField(error, "limits.max_skill_count", Map.of("min", 0)));
    assertThatThrownBy(() -> new Limits(null, -1L, null, null, null))
        .satisfies(error -> assertField(error, "limits.max_skill_bytes", Map.of("min", 0)));
    assertThatThrownBy(() -> new Limits(null, null, -1L, null, null))
        .satisfies(error -> assertField(error, "limits.max_context_tokens", Map.of("min", 0)));
    assertThatThrownBy(() -> new Limits(null, null, null, -1, null))
        .satisfies(error -> assertField(error, "limits.max_requests_per_window", Map.of("min", 0)));
  }

  @Test
  void aNonPositiveWindowIsRejectedAsAnOutOfRangeField() {
    assertThatThrownBy(() -> new Limits(null, null, null, null, 0))
        .satisfies(error -> assertField(error, "limits.window_seconds", Map.of("min", 1)));
  }

  @Test
  void aPolicyWithoutAStartIsRejectedAsAMissingField() {
    assertThatThrownBy(() -> new LimitPolicy(UUID.randomUUID(), null, OK, null, null))
        .isInstanceOfSatisfying(CodedException.class, error -> {
          assertThat(error.code()).isEqualTo("VALIDATION_ERROR");
          assertThat(LlmErrorCode.statusOf(error)).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
          assertThat(error.getMessage())
              .isEqualTo("Calibration limit policy identity or validity is invalid");
          assertThat(error.errors()).hasSize(1);
          assertThat(error.errors().get(0))
              .containsEntry("field", "effective_from")
              .containsEntry("code", "VALIDATION_REQUIRED");
        });
  }

  @Test
  void aPolicyThatEndsBeforeItStartsIsStillAnInternalInvariant() {
    Instant now = Instant.now();
    assertThatThrownBy(() -> new LimitPolicy(UUID.randomUUID(), null, OK, now, now))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static void assertField(Throwable error, String field, Map<String, Object> params) {
    assertThat(error).isInstanceOfSatisfying(CodedException.class, coded -> {
      assertThat(coded.code()).isEqualTo("VALIDATION_ERROR");
      assertThat(LlmErrorCode.statusOf(coded)).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
      assertThat(coded.errors()).hasSize(1);
      assertThat(coded.errors().get(0))
          .containsEntry("field", field)
          .containsEntry("code", "VALIDATION_OUT_OF_RANGE")
          .containsEntry("params", params);
    });
  }
}
