import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { GenericBadge } from '@2026-p4-fe/ui';
import { PipelineStep } from '../../models/evaluador.models';

/** Pasos del evaluador, con el que decidió el último escenario resaltado. */
@Component({
  selector: 'app-evaluation-pipeline',
  standalone: true,
  imports: [GenericBadge],
  templateUrl: './evaluation-pipeline.component.html',
  styleUrl: './evaluation-pipeline.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class EvaluationPipelineComponent {
  /** Pasos en orden. */
  readonly steps = input<PipelineStep[]>([]);
  /** Id del paso a resaltar, o null. */
  readonly highlighted = input<string | null>(null);
}
