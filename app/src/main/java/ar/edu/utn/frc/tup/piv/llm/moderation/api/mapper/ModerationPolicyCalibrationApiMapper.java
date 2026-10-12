package ar.edu.utn.frc.tup.piv.llm.moderation.api.mapper;

import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationPolicyCalibrationResponse;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationPolicyPreviewResponse;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationPolicyResponsesResponse;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationPolicyVersionRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.PolicyCalibration;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.PolicyPreview;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ResponsesStatus;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ExamResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyDiff;
import java.util.Map;
import java.util.TreeMap;

/** Traduce el estado de las respuestas, la calibración y la vista previa al
 * cable (severidad LOW/MEDIUM/HIGH). */
public final class ModerationPolicyCalibrationApiMapper {

  private ModerationPolicyCalibrationApiMapper() { }

  /** @param status estado de las respuestas guardadas
   * @return su forma en el cable */
  public static ModerationPolicyResponsesResponse toResponses(ResponsesStatus status) {
    return new ModerationPolicyResponsesResponse(
        status.providers().stream().map(ModerationPolicyCalibrationApiMapper::toItem).toList());
  }

  /** @param calibration lo recomendado por proveedor
   * @return su forma en el cable */
  public static ModerationPolicyCalibrationResponse toCalibration(PolicyCalibration calibration) {
    return new ModerationPolicyCalibrationResponse(calibration.providers().stream()
        .map(ModerationPolicyCalibrationApiMapper::toItem).toList());
  }

  /** @param preview diferencia y examen de una versión
   * @return su forma en el cable */
  public static ModerationPolicyPreviewResponse toPreview(PolicyPreview preview) {
    return new ModerationPolicyPreviewResponse(
        new ModerationPolicyPreviewResponse.Identity(preview.version(), preview.goldenVersion(),
            preview.activeVersion()),
        preview.diff().stream().map(ModerationPolicyCalibrationApiMapper::toChange).toList(),
        preview.exams().stream().map(ModerationPolicyCalibrationApiMapper::toExam).toList(),
        preview.meetsTarget());
  }

  private static ModerationPolicyResponsesResponse.Item toItem(
      ResponsesStatus.ProviderStatus one) {
    Map<String, Integer> byDataset = new TreeMap<>();
    byDataset.put("CALIBRATION", one.missing().calibration());
    byDataset.put("GOLDEN", one.missing().golden());
    return new ModerationPolicyResponsesResponse.Item(
        new ModerationPolicyResponsesResponse.Identity(one.provider(), one.model(), one.stored()),
        new ModerationPolicyResponsesResponse.Missing(one.missing().total(), byDataset,
            one.missing().oldest()),
        new ModerationPolicyResponsesResponse.Pace(one.pace().callsPerMinute(),
            one.pace().estimatedMinutes()),
        new ModerationPolicyResponsesResponse.Run(one.run().running(), one.run().stoppedReason()));
  }

  private static ModerationPolicyCalibrationResponse.Item toItem(PolicyCalibration.Provider one) {
    PolicyCalibration.Recommended recommended = one.recommended();
    Map<String, String> categories = new TreeMap<>();
    recommended.categories().forEach((category, severity) ->
        categories.put(category, severity.wire()));
    return new ModerationPolicyCalibrationResponse.Item(one.provider(),
        recommended.byCategory() ? "CATEGORY" : "SCORE",
        new ModerationPolicyVersionRequest.Threshold(recommended.thresholds().media(),
            recommended.thresholds().alta()),
        recommended.byCategory() ? categories : null,
        new ModerationPolicyCalibrationResponse.Tally(one.tally().blocked(),
            one.tally().blocking(), one.tally().falsePositives()),
        one.matchesActive());
  }

  private static ModerationPolicyPreviewResponse.Change toChange(PolicyDiff.Change change) {
    return new ModerationPolicyPreviewResponse.Change(change.kind().name(), change.key(),
        change.from(), change.to());
  }

  private static ModerationPolicyPreviewResponse.Exam toExam(PolicyPreview.ProviderExam one) {
    ExamResult exam = one.exam();
    return new ModerationPolicyPreviewResponse.Exam(exam.provider(), one.decides(),
        new ModerationPolicyPreviewResponse.Tally(exam.tally().cases(), exam.tally().blocking(),
            exam.tally().blocked(), exam.tally().severityHits()),
        exam.failures().falsePositives(), exam.failures().missedBlocks());
  }
}
