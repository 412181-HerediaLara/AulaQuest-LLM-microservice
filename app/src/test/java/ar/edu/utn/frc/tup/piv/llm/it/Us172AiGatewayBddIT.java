package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.ProviderRegistry;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog.CallRecord;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog.Outcome;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderDescriptor;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.annotation.DirtiesContext;

@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_CLASS)
class Us172AiGatewayBddIT extends AbstractIntegrationIT {
  @Autowired ProviderRegistry registry;
  @Autowired ModelInvocationService models;
  @Autowired GatewayUsageLog usageLog;

  @Test
  void providerRegistryRegistersFakeWhenEnabledForTests() {
    assertThat(registry.descriptors())
        .extracting(ProviderDescriptor::key)
        .contains("fake");
  }

  @Test
  void bdd1PersistedTutorConfigSelectsValidFakeProviderAndPassesTutorSchema() {
    seedFakeFunctionAssignment("tutor", "fake-tutor-valid");

    var result = models.invoke(ModelFunction.TUTOR, "system", "¿Cómo empiezo?", Duration.ofSeconds(1));

    assertThat(result.provider()).isEqualTo("fake");
    assertThat(result.model()).isEqualTo("fake-tutor-valid");
    assertThat(result.text()).contains("¿Qué estructura o patrón");

    CallRecord record = onlyRecordFor("fake-tutor-valid");
    assertThat(record.provider()).isEqualTo("fake");
    assertThat(record.outcome()).isEqualTo(Outcome.OK);
    assertThat(record.attempts()).isEqualTo(1);
    assertThat(record.outputTokens()).isGreaterThan(0);
  }

  @Test
  void bdd2PersistedTutorConfigSelectsInvalidFakeProviderAndSchemaRejectsWithoutRetry() {
    seedFakeFunctionAssignment("tutor", "fake-tutor-invalid");

    assertThatThrownBy(() -> models.invoke(ModelFunction.TUTOR, "system", "¿Cómo empiezo?", Duration.ofSeconds(1)))
        .isInstanceOf(InvalidModelResponseException.class)
        .hasMessageContaining("vacía");

    CallRecord record = onlyRecordFor("fake-tutor-invalid");
    assertThat(record.provider()).isEqualTo("fake");
    assertThat(record.outcome()).isEqualTo(Outcome.INVALID_RESPONSE);
    assertThat(record.attempts()).isEqualTo(1);
    assertThat(recordsFor("fake-tutor-invalid"))
        .extracting(CallRecord::outcome)
        .doesNotContain(Outcome.OK, Outcome.PROVIDER_ERROR, Outcome.TIMEOUT);
  }

  @Test
  void bdd3PersistedTutorConfigSelectsSlowFakeProviderAndGatewayReturnsControlledTimeout() throws Exception {
    seedFakeFunctionAssignment("tutor", "fake-tutor-slow");

    assertThatThrownBy(() -> models.invoke(ModelFunction.TUTOR, "system", "¿Cómo empiezo?", Duration.ofMillis(50)))
        .isInstanceOf(ModelTimeoutException.class)
        .hasMessageContaining("timeout");

    CallRecord record = onlyRecordFor("fake-tutor-slow");
    assertThat(record.provider()).isEqualTo("fake");
    assertThat(record.outcome()).isEqualTo(Outcome.TIMEOUT);
    assertThat(record.attempts()).isGreaterThanOrEqualTo(1);

    Thread.sleep(350);
    assertThat(recordsFor("fake-tutor-slow"))
        .extracting(CallRecord::outcome)
        .doesNotContain(Outcome.OK);
  }

  private CallRecord onlyRecordFor(String modelId) {
    List<CallRecord> records = recordsFor(modelId);
    assertThat(records).hasSize(1);
    return records.get(0);
  }

  private List<CallRecord> recordsFor(String modelId) {
    return usageLog.recent(500).stream()
        .filter(record -> record.function() == ModelFunction.TUTOR)
        .filter(record -> modelId.equals(record.model()))
        .toList();
  }
}
