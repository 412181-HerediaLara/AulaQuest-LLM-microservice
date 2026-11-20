package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialAuditOutboxAdapter;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderAdminFact;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderAdminEventPort;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;

/** Issue 511: el contrato con Backoffice sigue propuesto, así que los eventos de credenciales salen
 * solo si se enciende {@code llm.credentials.audit-events.enabled}. Apagado no se encola nada. */
class ProviderAdminEventsFlagTest {
  private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
  private final ApplicationContextRunner runner = new ApplicationContextRunner()
      .withBean(JdbcTemplate.class, () -> jdbc)
      .withBean(ObjectMapper.class, ObjectMapper::new)
      .withUserConfiguration(NoOpProviderAdminEvents.class, ProviderCredentialAuditOutboxAdapter.class);

  @Test
  void withoutTheFlagOrWithItOffNothingIsQueued() {
    var fact = new ProviderAdminFact(UUID.randomUUID(), ProviderAdminFact.Action.CREATED,
        new ProviderAdminFact.Subject(UUID.randomUUID(), "Groq", "openai-compatible", "GLOBAL", null,
            UUID.randomUUID()),
        CallerIdentity.ofUser(UUID.randomUUID(), "req-1", null), Instant.parse("2026-11-20T15:00:00Z"), null, null);

    runner.run(context -> {
      assertThat(context).hasSingleBean(ProviderAdminEventPort.class);
      assertThat(context.getBean(ProviderAdminEventPort.class)).isInstanceOf(NoOpProviderAdminEvents.class);
      assertThat(context.getBean(ProviderAdminEventPort.class).publish(fact)).isFalse();
    });
    runner.withPropertyValues("llm.credentials.audit-events.enabled=false").run(context ->
        assertThat(context.getBean(ProviderAdminEventPort.class)).isInstanceOf(NoOpProviderAdminEvents.class));
    verify(jdbc, never()).update(anyString(), (Object[]) any());
  }

  // PR 536: un valor que no es true ni false dejaba el puerto sin implementación y el servicio no levantaba.
  @Test
  void anyValueOtherThanTrueFallsBackToQueuingNothing() {
    for (String value : new String[] {"1", "yes", "on", ""}) {
      runner.withPropertyValues("llm.credentials.audit-events.enabled=" + value).run(context -> {
        assertThat(context).hasSingleBean(ProviderAdminEventPort.class);
        assertThat(context.getBean(ProviderAdminEventPort.class)).isInstanceOf(NoOpProviderAdminEvents.class);
      });
    }
  }

  @Test
  void theFlagIsReadWithoutCaringAboutCase() {
    runner.withPropertyValues("llm.credentials.audit-events.enabled=TRUE").run(context -> {
      assertThat(context).hasSingleBean(ProviderAdminEventPort.class);
      assertThat(context.getBean(ProviderAdminEventPort.class))
          .isInstanceOf(ProviderCredentialAuditOutboxAdapter.class);
    });
  }

  @Test
  void withTheFlagOnTheOutboxAdapterIsTheOnlyPublisher() {
    runner.withPropertyValues("llm.credentials.audit-events.enabled=true").run(context -> {
      assertThat(context).hasSingleBean(ProviderAdminEventPort.class);
      assertThat(context.getBean(ProviderAdminEventPort.class))
          .isInstanceOf(ProviderCredentialAuditOutboxAdapter.class);
    });
  }
}
