package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationAuditPort.AuditAction;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationAuditPort.AuditActor;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationAuditPort.AuditCorrelation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationAuditPort.AuditEvent;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationAuditPort.AuditEvidence;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationAuditPort.AuditIntegrity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationAuditPort.AuditMetadata;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationAuditPort.AuditPage;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationAuditPort.AuditQuery;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationAuditPort.AuditScope;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * IT del registro de auditoría de calibración de {@link AuditRepository} (V112): el recurso
 * auditado es la corrida, el desafío o el curso según el alcance, y la lectura pagina por
 * curso/cohorte con filtros de rango temporal y acción.
 *
 * <p>No hay {@code @AfterEach}: {@code audit_events} es append-only por trigger
 * ({@code prevent_mutation}, {@code V1__schema_and_rubric.sql}), así que borrar no es posible sin
 * desactivar la protección. Cada test usa course/challenge/run aleatorios para aislarse.
 */
class CalibrationAuditRepositoryIT extends AbstractIntegrationIT {

  private static final String DIGEST = "c".repeat(64);

  @Autowired AuditRepository audit;

  @Test
  void appendsEventsAndPagesThemByCourseTimeRangeAndAction() {
    UUID course = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    UUID run = UUID.randomUUID();
    // audit_events es compartida y append-only: las acciones llevan un sufijo propio de la corrida
    // para que la consulta global devuelva exactamente los eventos de este test.
    String suffix = "_IT_" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
    String created = "CALIBRATION_DRAFT_CREATED" + suffix;
    String queued = "CALIBRATION_RUN_QUEUED" + suffix;
    Instant base = Instant.now().minus(1, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MILLIS);
    AuditEvent courseEvent = event(new AuditScope(course, null, null), created, base,
        Map.of("draftId", "d-1"));
    AuditEvent challengeEvent = event(new AuditScope(course, challenge, null),
        "CALIBRATION_DRAFT_UPDATED" + suffix, base.plusSeconds(60), Map.of());
    AuditEvent runEvent = event(new AuditScope(course, challenge, run), queued,
        base.plusSeconds(120), Map.of("runId", run.toString()));
    audit.append(courseEvent);
    audit.append(challengeEvent);
    audit.append(runEvent);
    AuditEvent otherCourseEvent =
        event(new AuditScope(UUID.randomUUID(), null, null), queued, base, Map.of());
    audit.append(otherCourseEvent);

    AuditPage all = audit.findByCourse(course, new AuditQuery(null, null, null, 0, 10));
    assertThat(all.totalElements()).isEqualTo(3);
    assertThat(all.events()).containsExactly(runEvent, challengeEvent, courseEvent);

    assertThat(resourceOf(courseEvent)).isEqualTo(course);
    assertThat(resourceOf(challengeEvent)).isEqualTo(challenge);
    assertThat(resourceOf(runEvent)).isEqualTo(run);

    AuditPage secondPage = audit.findByCourse(course, new AuditQuery(null, null, " ", 1, 2));
    assertThat(secondPage.totalElements()).isEqualTo(3);
    assertThat(secondPage.events()).containsExactly(courseEvent);

    AuditPage ranged = audit.findByCourse(course,
        new AuditQuery(base.plusSeconds(30), base.plusSeconds(90), null, 0, 10));
    assertThat(ranged.events()).containsExactly(challengeEvent);

    AuditPage byAction = audit.findByCourse(course,
        new AuditQuery(base, null, queued, 0, 10));
    assertThat(byAction.events()).containsExactly(runEvent);

    AuditPage global = audit.findAll(new AuditQuery(base, base.plusSeconds(121), queued, 0, 50));
    assertThat(global.totalElements()).isEqualTo(2);
    assertThat(global.events()).containsExactly(runEvent, otherCourseEvent);
    assertThat(audit.findAll(new AuditQuery(base.plusSeconds(1), null, queued, 0, 50)).events())
        .containsExactly(runEvent);
    assertThat(audit.findAll(new AuditQuery(null, null, created, 0, 50)).events())
        .containsExactly(courseEvent);
  }

  private UUID resourceOf(AuditEvent event) {
    return jdbc.queryForObject("select resource_id from llm.audit_events where id=?", UUID.class,
        event.eventId());
  }

  private static AuditEvent event(AuditScope scope, String action, Instant at,
      Map<String, String> details) {
    return new AuditEvent(UUID.randomUUID(), new AuditMetadata(scope,
        new AuditActor(TEACHER, "TEACHER"), new AuditAction(action, "IT_REASON"),
        new AuditCorrelation("req-audit", "00-trace-audit-01"),
        new AuditEvidence(new AuditIntegrity(1, DIGEST), details, at)));
  }
}
