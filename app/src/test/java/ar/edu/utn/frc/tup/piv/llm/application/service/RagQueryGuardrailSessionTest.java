package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Estado interno del cooldown anti-flood: no puede crecer sin límite. */
class RagQueryGuardrailSessionTest {

  private final RagQueryGuardrail guardrail = new RagQueryGuardrail();

  @Test
  void sessionsOutsideTheCooldownWindowArePruned() {
    String vieja = "session-vieja-" + UUID.randomUUID();
    String nueva = "session-nueva-" + UUID.randomUUID();
    assertThat(guardrail.validate("¿qué es un árbol AVL?", vieja).valid()).isTrue();
    assertThat(guardrail.validate("¿qué es un árbol B?", nueva).valid()).isTrue();
    assertThat(guardrail.trackedSessions()).isEqualTo(2);

    // Dos segundos después la ventana de cooldown (1200 ms) ya pasó: ninguna
    // marca queda viva y el mapa no acumula una entrada por alumno.
    guardrail.pruneSessions(Instant.now().plusSeconds(2));

    assertThat(guardrail.trackedSessions()).isZero();
  }

  @Test
  void aSessionInsideTheWindowSurvivesThePrune() {
    String sesion = "session-activa-" + UUID.randomUUID();
    assertThat(guardrail.validate("¿qué es un árbol AVL?", sesion).valid()).isTrue();

    guardrail.pruneSessions(Instant.now());

    assertThat(guardrail.trackedSessions()).isEqualTo(1);
    // Y el cooldown sigue vigente para esa sesión.
    assertThat(guardrail.validate("¿y un árbol B?", sesion).status())
        .isEqualTo("BLOCKED_RATE_LIMIT");
  }
}
