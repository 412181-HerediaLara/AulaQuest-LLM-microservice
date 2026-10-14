import { ChangeDetectionStrategy, Component, input, output, signal } from '@angular/core';
import { GenericBadge, GenericButton, GenericCard, GenericDrawer, GenericDisclosure, GenericEmptyState, GenericInput, GenericSelect, GenericTextarea } from '@2026-p4-fe/ui';

import type {
  EvaluatorSkillSummary,
  EvaluatorSkillVersion,
  SkillState
} from '../models/skill.models';

@Component({
  selector: 'wb-skill-detail-drawer',
  standalone: true,
  imports: [GenericBadge, GenericButton, GenericCard, GenericDrawer, GenericDisclosure, GenericEmptyState, GenericInput, GenericSelect, GenericTextarea],
  templateUrl: './skill-detail-drawer.component.html',
  styleUrl: './skill-detail-drawer.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class SkillDetailDrawerComponent {
  readonly skill = input<EvaluatorSkillSummary | null>(null);
  readonly versions = input<readonly EvaluatorSkillVersion[]>([]);
  readonly isOpen = input<boolean>(false);

  readonly closed = output<void>();
  readonly transitionState = output<{
    skillKey: string;
    versionId: string;
    target: SkillState;
    reason: string;
  }>();
  readonly createVersion = output<{ skillKey: string; contentMarkdown: string }>();

  /**
   * Emisión de edición de metadata.
   *
   * DECISIÓN ARQUITECTURAL SOBRE 'If-Match' EN VersionedSkillsController:
   * Al inspeccionar `VersionedSkillsController.updateMetadata` y `SkillManagementService`:
   *   - En el backend, `@RequestHeader(value = "If-Match", required = false) String ifMatch`
   *     compara optimistic concurrency contra la versión entera actual:
   *     `ifMatch.equals(Integer.toString(current.result().version()))`.
   *   - Si no coincide, lanza `SkillVersionConflictException` (HTTP 409 / 412).
   *   - En el HTTP contract del backend, `If-Match` es opcional (`required = false`), lo que
   *     permite actualizaciones forzadas si no se suministra.
   *   - Decisión de cliente: El drawer calcula la última versión conocida a partir de
   *     `versions()` y expone `ifMatch?: string` opcional en el payload de `editMetadata`.
   *     Esto proporciona control de concurrencia optimista seguro para evitar lost updates
   *     sin romper llamadas cuando no se especifica.
   */
  readonly editMetadata = output<{
    skillKey: string;
    name?: string;
    description?: string;
    visibility?: 'PUBLIC' | 'PRIVATE';
    ifMatch?: string;
  }>();
  readonly cloneSkill = output<{ skillKey: string; newSkillKey: string; newName: string }>();
  readonly cloneVersion = output<{ skillVersionId: string; targetSkillKey: string }>();

  readonly selectedVersion = signal<EvaluatorSkillVersion | null>(null);

  readonly showNewVersionForm = signal(false);
  readonly newVersionPrompt = signal('');
  readonly transitionReason = signal('');

  readonly showEditForm = signal(false);
  readonly editName = signal('');
  readonly editDescription = signal('');
  readonly editVisibility = signal<'PUBLIC' | 'PRIVATE'>('PRIVATE');
  private readonly editVisibilityChanged = signal(false);
  readonly visibilityOptions = [
    { value: 'PRIVATE', label: 'Privada' },
    { value: 'PUBLIC', label: 'Pública' }
  ];

  readonly showCloneForm = signal(false);
  readonly cloneTargetKey = signal('');
  readonly cloneTargetName = signal('');

  readonly showCloneVersionForm = signal(false);
  readonly cloneVersionTargetKey = signal('');

  onClose(): void {
    this.selectedVersion.set(null);
    this.showNewVersionForm.set(false);
    this.newVersionPrompt.set('');
    this.showEditForm.set(false);
    this.showCloneForm.set(false);
    this.showCloneVersionForm.set(false);
    this.cloneVersionTargetKey.set('');
    this.closed.emit();
  }

  openEditForm(): void {
    const s = this.skill();
    this.editName.set(s?.name ?? '');
    this.editDescription.set('');
    this.editVisibility.set(s?.visibility ?? 'PRIVATE');
    this.editVisibilityChanged.set(false);
    this.showEditForm.set(true);
  }

  setEditVisibility(value: string): void {
    this.editVisibility.set(value === 'PUBLIC' ? 'PUBLIC' : 'PRIVATE');
    this.editVisibilityChanged.set(true);
  }

  onSubmitEdit(): void {
    const s = this.skill();
    if (!s) return;

    // Concurrencia optimista: version number de la versión más reciente en la lista de versiones
    const currentVersions = this.versions();
    const latestVersion = currentVersions.length > 0
      ? currentVersions.reduce((max, v) => (v.version > max.version ? v : max), currentVersions[0])
      : null;
    const ifMatch = latestVersion ? latestVersion.version.toString() : undefined;

    this.editMetadata.emit({
      skillKey: s.skillKey,
      name: this.editName().trim() || undefined,
      description: this.editDescription().trim() || undefined,
      ...(this.editVisibilityChanged() ? { visibility: this.editVisibility() } : {}),
      ifMatch
    });
    this.showEditForm.set(false);
  }

  onSubmitClone(): void {
    const s = this.skill();
    const newSkillKey = this.cloneTargetKey().trim();
    const newName = this.cloneTargetName().trim();
    if (!s || !newSkillKey || !newName) return;
    this.cloneSkill.emit({ skillKey: s.skillKey, newSkillKey, newName });
    this.showCloneForm.set(false);
    this.cloneTargetKey.set('');
    this.cloneTargetName.set('');
  }

  onSelectVersion(version: EvaluatorSkillVersion): void {
    if (this.selectedVersion()?.skillVersionId === version.skillVersionId) {
      this.selectedVersion.set(null);
      this.showCloneVersionForm.set(false);
      this.cloneVersionTargetKey.set('');
    } else {
      this.selectedVersion.set(version);
      this.showCloneVersionForm.set(false);
      this.cloneVersionTargetKey.set('');
    }
  }

  openCloneVersionForm(version: EvaluatorSkillVersion): void {
    this.selectedVersion.set(version);
    this.cloneVersionTargetKey.set(`${version.skillKey}-v${version.version}-clone`);
    this.showCloneVersionForm.set(true);
  }

  onSubmitCloneVersion(): void {
    const v = this.selectedVersion();
    const targetSkillKey = this.cloneVersionTargetKey().trim();
    if (!v || !targetSkillKey) return;

    this.cloneVersion.emit({
      skillVersionId: v.skillVersionId,
      targetSkillKey
    });
    this.showCloneVersionForm.set(false);
    this.cloneVersionTargetKey.set('');
  }

  onTransition(versionId: string, target: SkillState): void {
    const s = this.skill();
    const reason = this.transitionReason().trim();
    if (!s || !reason) return;
    this.transitionState.emit({ skillKey: s.skillKey, versionId, target, reason });
  }

  onSubmitNewVersion(): void {
    const s = this.skill();
    const prompt = this.newVersionPrompt().trim();
    if (!s || !prompt) return;

    this.createVersion.emit({ skillKey: s.skillKey, contentMarkdown: prompt });
    this.newVersionPrompt.set('');
    this.showNewVersionForm.set(false);
  }
}
