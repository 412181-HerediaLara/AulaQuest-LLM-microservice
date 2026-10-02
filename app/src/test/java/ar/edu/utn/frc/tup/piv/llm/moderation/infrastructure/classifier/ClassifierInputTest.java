package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ContextMessage;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ClassifierInputTest {

    @Test
    void ordersContextAroundTheCandidateAndDropsSenderIds() {
        ClassificationRequest request = new ClassificationRequest("sos un pelotudo", List.of(
                new ContextMessage(1, "alumno-2", "bueno, perdon"),
                new ContextMessage(-1, "alumno-1", "y vos que sabes"),
                new ContextMessage(-2, "alumno-2", "no tenes idea")), "curso-42", "student");

        assertThat(ClassifierInput.render(request)).isEqualTo(
                "[-2] no tenes idea\n[-1] y vos que sabes\n[CANDIDATE] sos un pelotudo\n[+1] bueno, perdon");
    }

    @Test
    void candidateAloneWhenThereIsNoContext() {
        assertThat(ClassifierInput.render(new ClassificationRequest("hola", null, null, null)))
                .isEqualTo("[CANDIDATE] hola");
    }
}
