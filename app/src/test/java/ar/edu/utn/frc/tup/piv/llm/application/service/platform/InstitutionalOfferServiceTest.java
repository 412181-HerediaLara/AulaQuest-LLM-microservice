package ar.edu.utn.frc.tup.piv.llm.application.service.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InstitutionalAdoptionPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InstitutionalAdoptionPort.Decision;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InstitutionalCalibrationPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.platform.InstitutionalOfferService.Status;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Oferta institucional: estado por curso y decisión sobre la plantilla vigente. */
class InstitutionalOfferServiceTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID RUBRIC = UUID.randomUUID();
  private static final CallerIdentity TEACHER = CallerIdentity.ofUser(UUID.randomUUID(), "req", null);

  private final InstitutionalCalibrationPort calibration = mock(InstitutionalCalibrationPort.class);
  private final InstitutionalAdoptionPort adoptions = mock(InstitutionalAdoptionPort.class);
  private final InstitutionalOfferService service = new InstitutionalOfferService(calibration, adoptions);

  @Test
  void withoutAnInstitutionalProfileThereIsNoOffer() {
    when(calibration.profileRubric()).thenReturn(Optional.empty());

    var offer = service.offer(COURSE);

    assertThat(offer.status()).isEqualTo(Status.NONE);
    assertThat(offer.rubricVersionId()).isNull();
    assertThat(offer.decidedAt()).isNull();
  }

  @Test
  void aCourseThatDidNotDecideSeesItPending() {
    when(calibration.profileRubric()).thenReturn(Optional.of(RUBRIC));
    when(adoptions.find(COURSE, RUBRIC)).thenReturn(Optional.empty());

    var offer = service.offer(COURSE);

    assertThat(offer.status()).isEqualTo(Status.PENDING);
    assertThat(offer.rubricVersionId()).isEqualTo(RUBRIC);
  }

  @Test
  void aDecisionShowsAsAcceptedOrRejectedWithItsDate() {
    var when = Instant.parse("2026-11-02T10:00:00Z");
    when(calibration.profileRubric()).thenReturn(Optional.of(RUBRIC));
    when(adoptions.find(COURSE, RUBRIC)).thenReturn(Optional.of(new Decision(RUBRIC, true, TEACHER.delegatedUserId(), when)));
    assertThat(service.offer(COURSE).status()).isEqualTo(Status.ACCEPTED);
    assertThat(service.offer(COURSE).decidedAt()).isEqualTo(when);

    when(adoptions.find(COURSE, RUBRIC)).thenReturn(Optional.of(new Decision(RUBRIC, false, TEACHER.delegatedUserId(), when)));
    assertThat(service.offer(COURSE).status()).isEqualTo(Status.REJECTED);
  }

  @Test
  void decidingOnTheCurrentTemplateSavesTheDecisionWithItsAuthor() {
    when(calibration.lockProfileRubric()).thenReturn(Optional.of(RUBRIC));
    when(adoptions.find(COURSE, RUBRIC)).thenReturn(Optional.empty());

    when(calibration.profileRubric()).thenReturn(Optional.of(RUBRIC));
    var offer = service.decide(COURSE, RUBRIC, true, TEACHER);
    verify(calibration).lockProfileRubric();

    var saved = ArgumentCaptor.forClass(Decision.class);
    verify(adoptions).save(eq(COURSE), saved.capture());
    assertThat(saved.getValue().accepted()).isTrue();
    assertThat(saved.getValue().rubricVersionId()).isEqualTo(RUBRIC);
    assertThat(saved.getValue().decidedBy()).isEqualTo(TEACHER.delegatedUserId());
    assertThat(offer.rubricVersionId()).isEqualTo(RUBRIC);
  }

  @Test
  void decidingOnATemplateThatIsNotTheCurrentOneIs409AndSavesNothing() {
    when(calibration.lockProfileRubric()).thenReturn(Optional.of(UUID.randomUUID()));
    assertThatThrownBy(() -> service.decide(COURSE, RUBRIC, true, TEACHER)).isInstanceOfSatisfying(CodedException.class,
        e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_INSTITUTIONAL_OFFER_STALE));

    when(calibration.lockProfileRubric()).thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.decide(COURSE, RUBRIC, false, TEACHER)).isInstanceOfSatisfying(CodedException.class,
        e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_INSTITUTIONAL_OFFER_STALE));
    verify(adoptions, never()).save(any(), any());
  }
}
