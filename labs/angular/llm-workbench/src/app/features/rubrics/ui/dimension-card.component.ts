import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';
import { GenericBadge, GenericCard, GenericInput } from '@2026-p4-fe/ui';

import type { RubricDimension } from '../models/rubric.models';

@Component({
  selector: 'wb-dimension-card',
  standalone: true,
  imports: [GenericBadge, GenericCard, GenericInput],
  templateUrl: './dimension-card.component.html',
  styleUrl: './dimension-card.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class DimensionCardComponent {
  readonly dimension = input.required<RubricDimension>();
  readonly readOnly = input<boolean>(false);
  readonly weightChange = output<number>();

  onWeightChange(value: string): void {
    if (value.trim().length === 0) return;
    const weight = Number(value);
    if (Number.isFinite(weight)) this.weightChange.emit(weight);
  }
}
