package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentChatConversationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookSourcePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TutorProfilePort;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.TutorProfile;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.TutorProfile.AnswerLength;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.TutorProfile.Depth;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.TutorProfile.TeachingStyle;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.TutorProfile.Tone;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/** Perfiles del profesor del cuaderno (V279) con Postgres real: el predeterminado y el de cada
 * conversación se guardan por separado, ninguno se ve entre alumnos ni entre cursos, y se van con
 * su conversación y con la cohorte al archivarse. */
@DisplayName("Perfil del profesor del cuaderno")
class NotebookTutorProfilesIT extends AbstractIntegrationIT {
  private static final TutorProfile SOCRATIC = TutorProfile.of(Tone.ENCOURAGING, TeachingStyle.SOCRATIC,
      Depth.BASIC, AnswerLength.BRIEF).withText("Ada", "Usá ejemplos de fútbol");
  private static final TutorProfile FORMAL = TutorProfile.of(Tone.FORMAL, null, null, null);

  @Autowired TutorProfilePort profiles;
  @Autowired AgentChatConversationPort conversations;
  @Autowired NotebookSourcePort sources;
  @Autowired JdbcTemplate jdbc;

  private final UUID course = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();

  private int rows(UUID cohort) {
    return jdbc.queryForObject("select count(*) from llm.notebook_tutor_profiles where course_cohort_id = ?",
        Integer.class, cohort);
  }

  @Test
  void theDefaultAndTheProfileOfEachConversationAreStoredSeparately() {
    var parcial = conversations.create(course, student, "Parcial 1");
    var final_ = conversations.create(course, student, "Final");

    profiles.save(course, student, null, FORMAL);
    profiles.save(course, student, parcial.id(), SOCRATIC);

    assertThat(profiles.find(course, student, null)).contains(FORMAL);
    assertThat(profiles.find(course, student, parcial.id())).contains(SOCRATIC);
    assertThat(profiles.find(course, student, final_.id())).isEmpty();
    assertThat(rows(course)).isEqualTo(2);
  }

  @Test
  void savingAgainReplacesTheProfileInsteadOfAddingAnother() {
    var conversation = conversations.create(course, student, "Repaso");
    profiles.save(course, student, null, FORMAL);
    profiles.save(course, student, conversation.id(), FORMAL);

    profiles.save(course, student, null, SOCRATIC);
    profiles.save(course, student, conversation.id(), SOCRATIC);

    assertThat(profiles.find(course, student, null)).contains(SOCRATIC);
    assertThat(profiles.find(course, student, conversation.id())).contains(SOCRATIC);
    assertThat(rows(course)).isEqualTo(2);
  }

  @Test
  void aProfileBelongsToItsStudentAndCourseOnly() {
    var conversation = conversations.create(course, student, "Mía");
    profiles.save(course, student, null, FORMAL);
    profiles.save(course, student, conversation.id(), SOCRATIC);
    UUID other = UUID.randomUUID();

    assertThat(profiles.find(course, other, null)).isEmpty();
    assertThat(profiles.find(course, other, conversation.id())).isEmpty();
    assertThat(profiles.find(UUID.randomUUID(), student, null)).isEmpty();
    assertThat(profiles.delete(course, other, conversation.id())).isFalse();
    assertThat(profiles.delete(course, other, null)).isFalse();
    assertThat(rows(course)).isEqualTo(2);
  }

  @Test
  void eachStudentHasTheirOwnDefaultInTheSameCourse() {
    UUID other = UUID.randomUUID();

    profiles.save(course, student, null, FORMAL);
    profiles.save(course, other, null, SOCRATIC);

    assertThat(profiles.find(course, student, null)).contains(FORMAL);
    assertThat(profiles.find(course, other, null)).contains(SOCRATIC);
  }

  @Test
  void resettingDeletesOnlyTheProfileSavedThere() {
    var conversation = conversations.create(course, student, "Repaso");
    profiles.save(course, student, null, FORMAL);
    profiles.save(course, student, conversation.id(), SOCRATIC);

    assertThat(profiles.delete(course, student, conversation.id())).isTrue();

    assertThat(profiles.find(course, student, conversation.id())).isEmpty();
    assertThat(profiles.find(course, student, null)).contains(FORMAL);
    assertThat(profiles.delete(course, student, conversation.id())).isFalse();
  }

  @Test
  void deletingAConversationTakesItsProfileAndLeavesTheDefault() {
    var doomed = conversations.create(course, student, "A borrar");
    profiles.save(course, student, null, FORMAL);
    profiles.save(course, student, doomed.id(), SOCRATIC);

    assertThat(conversations.delete(doomed.id(), course, student)).isTrue();

    assertThat(rows(course)).isEqualTo(1);
    assertThat(profiles.find(course, student, null)).contains(FORMAL);
  }

  @Test
  void archivingTheCohortDeletesItsProfilesAndOnlyThose() {
    UUID otherCourse = UUID.randomUUID();
    var conversation = conversations.create(course, student, "Repaso");
    profiles.save(course, student, null, FORMAL);
    profiles.save(course, student, conversation.id(), SOCRATIC);
    profiles.save(otherCourse, student, null, FORMAL);

    sources.deleteByCohort(course);
    sources.deleteByCohort(course);

    assertThat(rows(course)).isZero();
    assertThat(profiles.find(otherCourse, student, null)).contains(FORMAL);
  }

  @Test
  void theDatabaseRejectsAnOptionOutsideTheCatalog() {
    assertThatThrownBy(() -> jdbc.update("insert into llm.notebook_tutor_profiles (organization_id,"
        + " course_cohort_id, learner_id, tone, teaching_style, depth, answer_length)"
        + " values (?, ?, ?, 'SARCASTIC', 'SOCRATIC', 'BASIC', 'BRIEF')",
        ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID, course, student))
        .isInstanceOf(DataIntegrityViolationException.class);
  }
}
