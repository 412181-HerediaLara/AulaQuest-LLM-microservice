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
    String sesion = "session-vieja-" + UUID.randomUUID();
    assertThat(guardrail.validate("¿qué es un árbol AVL?", sesion).valid()).isTrue();
    // Dentro de la ventana, la segunda consulta se frena.
    assertThat(guardrail.validate("¿y un árbol B?", sesion).status())
        .isEqualTo("BLOCKED_RATE_LIMIT");

    // Pasada la ventana, la marca se poda y la sesión vuelve a consultar: el
    // mapa no acumula una entrada por alumno de por vida.
    guardrail.pruneSessions(Instant.now().plusSeconds(2));

    assertThat(guardrail.validate("¿y un árbol B?", sesion).valid()).isTrue();
  }

  @Test
  void aBlockedQueryDoesNotConsumeTheCooldown() {
    String sesion = "session-bloqueada-" + UUID.randomUUID();
    assertThat(guardrail.validate("mierda de pregunta", sesion).status())
        .isEqualTo("BLOCKED_PROFANITY");

    // El intento bloqueado no gastó la ventana: la pregunta válida pasa.
    assertThat(guardrail.validate("¿qué es un árbol AVL?", sesion).valid()).isTrue();
  }
}
