import { ChangeDetectionStrategy, Component, computed, input, output, signal } from '@angular/core';
import { GenericBadge, GenericButton, GenericCard, GenericSelect } from '@2026-p4-fe/ui';
import type { GenericSelectOption } from '@2026-p4-fe/ui';

import type { FunctionAssignment, ModelDeployment } from '../models/shadow-models.models';

@Component({
  selector: 'wb-function-assignments-panel',
  standalone: true,
  imports: [GenericBadge, GenericButton, GenericCard, GenericSelect],
  templateUrl: './function-assignments-panel.component.html',
  styleUrl: './function-assignments-panel.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class FunctionAssignmentsPanelComponent {
  readonly models = input<readonly ModelDeployment[]>([]);
  readonly evaluatorAssignment = input<FunctionAssignment | null>(null);
  readonly tutorAssignment = input<FunctionAssignment | null>(null);

  readonly saveAssignment = output<{
    functionName: 'evaluator' | 'tutor';
    deploymentId: string;
  }>();

  readonly selectedEvaluatorModelId = signal<string>('');
  readonly selectedTutorModelId = signal<string>('');

  readonly modelOptions = computed<GenericSelectOption[]>(() =>
    this.models().map((m) => ({ value: m.id, label: `${m.providerKey} / ${m.modelId}` }))
  );

  onSaveEvaluator(): void {
    const id = this.selectedEvaluatorModelId();
    if (!id) return;
    this.saveAssignment.emit({ functionName: 'evaluator', deploymentId: id });
  }

  onSaveTutor(): void {
    const id = this.selectedTutorModelId();
    if (!id) return;
    this.saveAssignment.emit({ functionName: 'tutor', deploymentId: id });
  }

  getModelLabel(deploymentId?: string): string {
    if (!deploymentId) return 'No asignado';
    const found = this.models().find((m) => m.id === deploymentId);
    return found ? `${found.providerKey} / ${found.modelId}` : deploymentId;
  }
}
