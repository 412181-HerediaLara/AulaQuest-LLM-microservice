import { ChangeDetectionStrategy, Component, computed, input, output, signal } from '@angular/core';
import { GenericBadge, GenericButton, GenericCard, GenericSelect } from '@2026-p4-fe/ui';
import type { GenericSelectOption } from '@2026-p4-fe/ui';

import type { ModelDeployment } from '../models/shadow-models.models';

@Component({
  selector: 'wb-calibration-target-selector',
  standalone: true,
  imports: [GenericBadge, GenericButton, GenericCard, GenericSelect],
  templateUrl: './calibration-target-selector.component.html',
  styleUrl: './calibration-target-selector.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class CalibrationTargetSelectorComponent {
  readonly models = input<readonly ModelDeployment[]>([]);
  readonly currentTarget = input<ModelDeployment | null>(null);
  readonly loading = input<boolean>(false);

  readonly targetSelected = output<string>();
  readonly registerRequested = output();

  readonly selectedModelId = signal<string>('');

  readonly candidates = computed(() =>
    this.models().filter((m) => m.evaluatorState === 'CANDIDATE' || m.calibrationTarget)
  );

  readonly candidateOptions = computed<GenericSelectOption[]>(() =>
    this.candidates().map((m) => ({
      value: m.id,
      label: `${m.providerKey} / ${m.modelId} (${m.evaluatorState})${m.calibrationTarget ? ' ★ Actual' : ''}`
    }))
  );

  onSelectTarget(): void {
    const id = this.selectedModelId();
    if (!id) return;
    this.targetSelected.emit(id);
  }

  requestRegister(): void {
    this.registerRequested.emit();
  }
}
