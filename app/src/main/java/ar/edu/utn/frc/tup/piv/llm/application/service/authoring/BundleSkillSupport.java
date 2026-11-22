package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.application.port.in.SkillManagementUseCase;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunTargetsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ChallengeSubcalibrationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillSnapshotPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillVersionPort;
import org.springframework.stereotype.Component;

/** Colaboradores de skills del alta de un bundle y de lo que un desafío hereda.
 * @param skills alta de skills en línea
 * @param versions versiones de skills del catálogo
 * @param courseRuns calibración activa del curso
 * @param runs rúbrica que fijó cada corrida
 * @param snapshots skills exactas de cada corrida */
@Component
public record BundleSkillSupport(SkillManagementUseCase skills, SkillVersionPort versions,
    ChallengeSubcalibrationPort courseRuns, CalibrationRunTargetsPort runs, SkillSnapshotPort snapshots) { }
