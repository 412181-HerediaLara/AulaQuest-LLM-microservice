package ar.edu.utn.frc.tup.piv.llm.application.parameter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Thresholds;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ParameterSourcePort;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import org.junit.jupiter.api.Test;

class Par14ThresholdsTest {
  private final ObjectMapper mapper = new ObjectMapper();
  private static final java.util.UUID ORG = ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID;
  private final ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext scope =
      new ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext();
  private ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext.Binding binding;
  private final Par14Thresholds par14 = new Par14Thresholds(null, null, scope, Clock.systemUTC());

  @org.junit.jupiter.api.BeforeEach
  void bind() {
    binding = scope.bindOrganization(ORG);
  }

  @org.junit.jupiter.api.AfterEach
  void unbind() {
    binding.close();
  }

  private JsonNode json(String text) throws Exception {
    return mapper.readTree(text);
  }

  @Test
  void withoutAnEffectiveValueCalibrationFailsWithServiceUnavailable() {
    assertThatThrownBy(par14::forInstitutionalRun)
        .isInstanceOf(CodedException.class)
        .satisfies(error -> assertThat(((CodedException) error).code()).isEqualTo("SERVICE_UNAVAILABLE"));
    assertThatThrownBy(() -> par14.forRun(null))
        .isInstanceOf(CodedException.class)
        .satisfies(error -> assertThat(((CodedException) error).code()).isEqualTo("SERVICE_UNAVAILABLE"));
  }

  @Test
  void aPublishedObjectReplacesTheDefaults() throws Exception {
    assertThat(par14.update(ORG, json("{\"average\":3.5,\"dimension\":8}"), 2)).isTrue();

    assertThat(par14.forInstitutionalRun()).isEqualTo(new Thresholds(new BigDecimal("3.5"), 8));
  }

  @Test
  void theValueMayArriveAsJsonText() throws Exception {
    assertThat(par14.update(ORG, json("\"{\\\"average\\\":4,\\\"dimension\\\":9}\""), 1)).isTrue();

    assertThat(par14.forInstitutionalRun().dimension()).isEqualTo(9);
  }

  @Test
  void anOlderOrEqualVersionDoesNotReplace() throws Exception {
    par14.update(ORG, json("{\"average\":3,\"dimension\":8}"), 5);

    assertThat(par14.update(ORG, json("{\"average\":9,\"dimension\":9}"), 5)).isFalse();
    assertThat(par14.update(ORG, json("{\"average\":9,\"dimension\":9}"), 4)).isFalse();
    assertThat(par14.forInstitutionalRun().dimension()).isEqualTo(8);
  }

  @Test
  void invalidEventsAreIgnoredAndDoNotCreateAThresholdFallback() throws Exception {
    for (String invalid : new String[] {
        "{\"promedio\":5,\"dimension\":10}", "{\"average\":5}", "{\"average\":\"5\",\"dimension\":10}",
        "{\"average\":-1,\"dimension\":10}", "{\"average\":5,\"dimension\":101}",
        "{\"average\":5,\"dimension\":-1}", "{\"average\":5,\"dimension\":1.5}", "{\"average\":500,\"dimension\":10}",
        "{\"average\":100.9,\"dimension\":10}", "{\"average\":5,\"dimension\":\"10\"}",
        "\"not json\"", "null"}) {
      assertThat(par14.update(ORG, json(invalid), 1)).as(invalid).isFalse();
    }
    assertThat(par14.update(null, null, 1)).isFalse();
    // Un valor de plataforma sin lectura por HTTP no tiene de dónde aplicarse: no se dice que quedó guardado.
    assertThat(par14.update(null, json("{\"average\":5,\"dimension\":10}"), 2)).isFalse();
    assertThatThrownBy(par14::forInstitutionalRun)
        .isInstanceOf(CodedException.class)
        .satisfies(error -> assertThat(((CodedException) error).code()).isEqualTo("SERVICE_UNAVAILABLE"));
  }

  @Test
  void theCeilingItselfIsAccepted() throws Exception {
    assertThat(par14.update(ORG, json("{\"average\":100,\"dimension\":100}"), 1)).isTrue();

    assertThat(par14.forInstitutionalRun()).isEqualTo(new Thresholds(new BigDecimal("100"), 100));
  }
  @Test
  void platformRefreshesAfterTtlAndFailsClosedWhenRefreshFails() throws Exception {
    Clock clock = mock(Clock.class);
    Instant start = Instant.parse("2026-01-01T00:00:00Z");
    when(clock.instant()).thenReturn(start, start.plusSeconds(601), start.plusSeconds(1202),
        start.plusSeconds(1203));
    ParameterSourcePort source = mock(ParameterSourcePort.class);
    when(source.read(ORG, Par14Thresholds.KEY))
        .thenReturn(Optional.of(json("{\"average\":3,\"dimension\":8}")))
        .thenReturn(Optional.of(json("{\"average\":4,\"dimension\":9}")))
        .thenThrow(new IllegalStateException("offline"));
    Par14Thresholds thresholds = new Par14Thresholds(source, null, scope, clock);
    assertThat(thresholds.forInstitutionalRun().dimension()).isEqualTo(8);
    assertThat(thresholds.forInstitutionalRun().dimension()).isEqualTo(9);
    assertThatThrownBy(thresholds::forInstitutionalRun).isInstanceOf(CodedException.class);
    assertThatThrownBy(thresholds::forInstitutionalRun).isInstanceOf(CodedException.class);
    verify(source, times(3)).read(ORG, Par14Thresholds.KEY);
  }

  @Test
  void eventArrivingDuringPlatformRefreshWinsOverHttpResponse() throws Exception {
    Clock clock = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), java.time.ZoneOffset.UTC);
    AtomicReference<Par14Thresholds> thresholds = new AtomicReference<>();
    JsonNode event = json("{\"average\":3,\"dimension\":8}");
    JsonNode olderRead = json("{\"average\":4,\"dimension\":9}");
    ParameterSourcePort source = (organization, key) -> {
      thresholds.get().update(ORG, event, 5);
      return Optional.of(olderRead);
    };
    thresholds.set(new Par14Thresholds(source, null, scope, clock));
    assertThat(thresholds.get().forInstitutionalRun().dimension()).isEqualTo(8);
    assertThat(thresholds.get().update(ORG, olderRead, 4)).isFalse();
  }
}
