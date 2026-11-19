package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring;

import java.util.UUID;
import org.springframework.web.bind.annotation.BindParam;

/**
 * Lo opcional que trae el pedido del paquete del docente.
 *
 * @param challengeId desafío del curso; sin él, el paquete es del curso
 * @param courseName nombre del curso, para el contexto
 * @param challengeTitle título del desafío, para el contexto
 */
public record PackageQuery(@BindParam("challenge_id") UUID challengeId,
    @BindParam("course_name") String courseName, @BindParam("challenge_title") String challengeTitle) { }
