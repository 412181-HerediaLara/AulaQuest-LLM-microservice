import { ChangeDetectionStrategy, Component, computed, input, linkedSignal, output } from '@angular/core';
import { GenericBadge, GenericButton, GenericCallout, GenericCard, GenericCheckbox, GenericEmptyState } from '@2026-p4-fe/ui';

import type {
  ContextBudgetEstimate,
  CourseSkillAttachment,
  EvaluatorSkillSummary
} from '../models/skill.models';

@Component({
  selector: 'wb-course-skills-attachment-panel',
  standalone: true,
  imports: [GenericBadge, GenericButton, GenericCallout, GenericCard, GenericCheckbox, GenericEmptyState],
  templateUrl: './course-skills-attachment-panel.component.html',
  styleUrl: './course-skills-attachment-panel.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class CourseSkillsAttachmentPanelComponent {
  readonly catalog = input<readonly EvaluatorSkillSummary[]>([]);
  readonly attachedSkills = input<readonly CourseSkillAttachment[]>([]);
  readonly contextEstimate = input<ContextBudgetEstimate | null>(null);
  readonly canSave = input(true);
  readonly loadError = input<string | null>(null);

  /** Emits the selected skill keys on every selection/deselection. */
  readonly selectionChange = output<readonly string[]>();
  readonly updateAttachments = output<readonly string[]>();

  /**
   * Selección de skills del curso. Se deriva reactivamente de las skills
   * asignadas (pre-marcando las activas) y se resetea cuando cambian.
   */
  readonly selectedKeys = linkedSignal<readonly string[]>((): readonly string[] =>
    this.attachedSkills().filter((skill) => skill.isActive).map((skill) => skill.skillKey)
  );

  readonly selectedCount = computed(() => this.selectedKeys().length);

  readonly isSelected = computed(() => {
    const set = new Set(this.selectedKeys());
    return (key: string) => set.has(key);
  });

  initSelected(keys: readonly string[]): void {
    this.selectedKeys.set([...keys]);
    this.selectionChange.emit(this.selectedKeys());
  }

  toggleKey(key: string): void {
    const current = this.selectedKeys();
    const next = current.includes(key)
      ? current.filter((k) => k !== key)
      : [...current, key];
    this.selectedKeys.set(next);
    this.selectionChange.emit(next);
  }

  onSave(): void {
    if (!this.canSave()) return;
    this.updateAttachments.emit(this.selectedKeys());
  }
}
