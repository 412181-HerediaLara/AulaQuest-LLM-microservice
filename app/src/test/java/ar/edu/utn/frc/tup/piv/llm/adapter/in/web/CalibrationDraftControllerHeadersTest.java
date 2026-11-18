package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseMembershipFixtures;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationDraftService;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationResourceAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationDraftRun;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillAuthorizationPort;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** Los endpoints del borrador aceptan las cabeceras en minúscula (como las entrega el gateway) y en mayúscula. */
class CalibrationDraftControllerHeadersTest {

  private final UUID courseId = UUID.randomUUID();
  private final UUID draftId = UUID.randomUUID();
  private final UUID idempotencyKey = UUID.randomUUID();
  private CalibrationDraftService drafts;
  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    drafts = mock(CalibrationDraftService.class);
    var identity = mock(GoldenSetAuthorization.class);
    when(identity.requirePermittedUser())
        .thenReturn(new CallerIdentity("gateway", UUID.randomUUID(), "req-1", null));
    var authorization = new CalibrationResourceAuthorization(CourseMembershipFixtures.writerTeacher(),
        mock(CalibrationDraftPort.class), mock(SkillAuthorizationPort.class));
    var controller = new CalibrationDraftController(drafts, identity, authorization);
    mvc = MockMvcBuilders.standaloneSetup(controller)
        .addPlaceholderValue("app.api.private-path", "/api/llm").build();
    var run = new CalibrationDraftRun(UUID.randomUUID(), courseId, "COURSE", "QUEUED", 0,
        UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), null, null, "MANUAL",
        Instant.now(), null, null, null, null);
    when(drafts.startRun(eq(courseId), eq(draftId), eq(idempotencyKey), any())).thenReturn(run);
  }

  @Test
  void startRunAcceptsLowercaseHeadersAsTheGatewayDeliversThem() throws Exception {
    mvc.perform(post("/api/llm/courses/{c}/calibration-drafts/{d}/runs", courseId, draftId)
            .header("idempotency-key", idempotencyKey.toString())
            .header("x-request-id", "req-1")
            .header("traceparent", "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01"))
        .andExpect(status().isAccepted());
    verify(drafts).startRun(eq(courseId), eq(draftId), eq(idempotencyKey), any());
  }

  @Test
  void startRunAcceptsCanonicalCaseHeaders() throws Exception {
    mvc.perform(post("/api/llm/courses/{c}/calibration-drafts/{d}/runs", courseId, draftId)
            .header("Idempotency-Key", idempotencyKey.toString())
            .header("X-Request-Id", "req-1"))
        .andExpect(status().isAccepted());
  }
}
