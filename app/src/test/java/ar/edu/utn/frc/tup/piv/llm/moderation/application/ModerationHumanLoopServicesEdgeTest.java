package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.CreateModerationAppealCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ModerationIncidentSummary;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationAppealRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationIncidentRepositoryPort;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Validation and edge paths of the human-loop services (plan B, switched off by TEC-01). */
@SuppressWarnings("deprecation")
class ModerationHumanLoopServicesEdgeTest {

    private final ModerationAppealService appeals = new ModerationAppealService(
            mock(ModerationAppealRepositoryPort.class), mock(ModerationIncidentRepositoryPort.class));

    private static HttpStatus statusOf(Runnable call) {
        try {
            call.run();
            return HttpStatus.OK;
        } catch (ResponseStatusException e) {
            return HttpStatus.valueOf(e.getStatusCode().value());
        }
    }

    @Test
    void appealNeedsAnIncidentAndAnAuthenticatedUser() {
        String reason = "Era un mensaje legitimo con enlaces de la catedra";

        assertThat(statusOf(() -> appeals.createAppeal(new CreateModerationAppealCommand(null, "alumno-1", reason))))
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(statusOf(() -> appeals.createAppeal(new CreateModerationAppealCommand(UUID.randomUUID(), " ", reason))))
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void readingAnAppealNeedsItsIdAndAnAuthenticatedUser() {
        assertThat(statusOf(() -> appeals.getAppeal(null, "alumno-1"))).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(statusOf(() -> appeals.getAppeal(UUID.randomUUID(), null))).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void incidentSummaryHidesPurgedTextAndDefaultsTheDecision() {
        OffsetDateTime now = OffsetDateTime.now();

        ModerationIncidentSummary purged = ModerationIncidentSummary.of(
                new ModerationIncidentSummary.Identity(UUID.randomUUID(), now, "curso-42"),
                new ModerationIncidentSummary.PreviewSource("texto", true), "SPAM", null,
                new ModerationIncidentSummary.Appeal(false, null));
        ModerationIncidentSummary withoutPreview = ModerationIncidentSummary.of(
                new ModerationIncidentSummary.Identity(UUID.randomUUID(), now, "curso-42"),
                new ModerationIncidentSummary.PreviewSource(null, false), "SPAM", "BLOCK",
                new ModerationIncidentSummary.Appeal(false, null));

        assertThat(purged.messagePreview()).isEqualTo("PURGED");
        assertThat(purged.decision()).isEqualTo("BLOCK");
        assertThat(withoutPreview.messagePreview()).isNull();
    }

    @Test
    void purgeJobNeverLetsAFailureEscape() {
        ModerationPurgeService purgeService = mock(ModerationPurgeService.class);
        when(purgeService.purgeExpiredEvidence()).thenThrow(new IllegalStateException("db down"));

        assertThatCode(() -> new ModerationEvidencePurgeJob(purgeService).executePurge()).doesNotThrowAnyException();
    }
}
