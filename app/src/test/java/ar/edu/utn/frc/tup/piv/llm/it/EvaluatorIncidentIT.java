package ar.edu.utn.frc.tup.piv.llm.it;

import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluatorIncidentRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluatorIncidentRepository.EvaluatorIncident;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Apertura de incidentes de evaluador contra PostgreSQL real (D-109, D-111).
 *
 * <p>La distinción entre incidente nuevo y preexistente es la que evita que
 * {@code EVALUATOR_UNAVAILABLE} se reemita por cada intento diferido mientras el
 * evaluador sigue caído. Es una garantía de SQL, no de Java: depende de lo que
 * devuelva el {@code select} del incidente abierto. El test unitario con
 * {@code mock(JdbcTemplate)} no puede probarla, porque sólo verifica que se llamó
 * a un método.
 */
class EvaluatorIncidentIT extends AbstractIntegrationIT {

  private static final String REASON = "IT_EVALUATOR_DOWN";
  private static final int THREADS = 8;

  @Autowired EvaluatorIncidentRepository incidents;

  @BeforeEach
  void isolateOpenIncident() {
    jdbc.update(
        "update llm.evaluator_incidents set status = 'RESOLVED', resolved_at = now()"
            + " where status = 'OPEN'");
  }

  @AfterEach
  void cleanUp() {
    jdbc.update("delete from llm.evaluator_incidents where reason_code = ?", REASON);
  }

  @Test
  @DisplayName("el primer diferimiento abre el incidente y el segundo lo reutiliza sin crear otro")
  void secondDeferralReusesTheOpenIncident() {
    var first = incidents.openIncidentIfNone(REASON, null);
    var second = incidents.openIncidentIfNone(REASON, null);

    assertThat(first).isPresent();
    assertThat(second).as("no debe abrir un incidente nuevo si ya hay uno OPEN").isEmpty();
    assertThat(first.get().id()).isEqualTo(incidents.findOpenIncident().orElseThrow().id());
    assertThat(countByStatus("OPEN")).isEqualTo(1);
  }

  @Test
  @DisplayName("el incidente se reabre después de resolverse el anterior, sin borrar el resolved")
  void incidentCanBeReopenedAfterResolution() {
    var first = incidents.openIncidentIfNone(REASON, null).orElseThrow();
    incidents.resolveIncident(first.id());

    assertThat(incidents.findOpenIncident()).isEmpty();

    var reopened = incidents.openIncidentIfNone(REASON, null);
    assertThat(reopened).isPresent();
    assertThat(reopened.get().id()).isNotEqualTo(first.id());
    assertThat(countByStatus("RESOLVED")).as("el incidente resuelto se conserva para auditoría").isEqualTo(1);
    assertThat(countByStatus("OPEN")).isEqualTo(1);
  }

  @Test
  @DisplayName("aperturas concurrentes no dejan dos incidentes OPEN del mismo motivo")
  void concurrentOpeningsLeaveASingleOpenIncident() throws Exception {
    List<Callable<Optional<EvaluatorIncident>>> tasks = new ArrayList<>();
    for (int i = 0; i < THREADS; i++) {
      tasks.add(() -> {
        try (var bound = organizationScope.bindOrganization(TestOrganization.ID)) {
          return incidents.openIncidentIfNone(REASON, null);
        }
      });
    }
    ExecutorService pool = Executors.newFixedThreadPool(THREADS);
    int created;
    try {
      List<Future<Optional<EvaluatorIncident>>> futures = pool.invokeAll(tasks);
      created = 0;
      for (Future<Optional<EvaluatorIncident>> future : futures) {
        if (future.get().isPresent()) {
          created++;
        }
      }
    } finally {
      pool.shutdownNow();
    }

    // El índice parcial único más `ON CONFLICT DO NOTHING` permite que una sola
    // llamada cree el incidente; las demás lo observan como ya existente.
    assertThat(countByStatus("OPEN")).as("no puede haber dos incidentes OPEN del mismo motivo").isEqualTo(1);
    assertThat(created).isEqualTo(1);
  }

  private int countByStatus(String status) {
    return jdbc.queryForObject(
        "select count(*) from llm.evaluator_incidents where reason_code = ? and status = ?",
        Integer.class,
        REASON,
        status);
  }
}
