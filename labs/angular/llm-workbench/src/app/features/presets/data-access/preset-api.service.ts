import { HttpClient, HttpHeaders, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, map } from 'rxjs';

import { environment } from '../../../../environments/environment';
import { generateUuidV4 } from '../../../core/util/uuid';
import type {
  ClonedRubricResult,
  ClonedRubricWire,
  PresetDetail,
  PresetDetailWire,
  PresetDimension,
  PresetDimensionWire,
  PresetPage,
  PresetPageWire,
  PresetSummary,
  PresetSummaryWire,
  PublishPresetRequest
} from '../models/preset.models';

function mapDimensionFromWire(wire: PresetDimensionWire): PresetDimension {
  return {
    key: wire.key,
    label: wire.label,
    criterion: wire.criterion,
    weight: wire.weight,
    anchors: {
      low: {
        behavior: wire.anchors?.low?.behavior ?? '',
        referenceScore: wire.anchors?.low?.referenceScore ?? wire.anchors?.low?.reference_score ?? 0,
        example: wire.anchors?.low?.example
      },
      medium: {
        behavior: wire.anchors?.medium?.behavior ?? '',
        referenceScore: wire.anchors?.medium?.referenceScore ?? wire.anchors?.medium?.reference_score ?? 0,
        example: wire.anchors?.medium?.example
      },
      high: {
        behavior: wire.anchors?.high?.behavior ?? '',
        referenceScore: wire.anchors?.high?.referenceScore ?? wire.anchors?.high?.reference_score ?? 0,
        example: wire.anchors?.high?.example
      }
    }
  };
}

function mapSummaryFromWire(wire: PresetSummaryWire): PresetSummary {
  return {
    id: wire.id,
    title: wire.title,
    authorName: wire.authorName ?? wire.author_name,
    visibility: wire.visibility,
    dimensionCount: wire.dimensionCount ?? wire.dimension_count,
    goldenSetCaseCount: wire.goldenSetCaseCount ?? wire.golden_set_case_count,
    createdAt: wire.createdAt ?? wire.created_at
  };
}

function mapDetailFromWire(wire: PresetDetailWire): PresetDetail {
  const rawRubric = wire.rubricSnapshot ?? wire.rubric_snapshot ?? {};
  const rawDimensions = Array.isArray(rawRubric['customDimensions'] ?? rawRubric['custom_dimensions'] ?? rawRubric['dimensions'])
    ? ((rawRubric['customDimensions'] ?? rawRubric['custom_dimensions'] ?? rawRubric['dimensions']) as readonly PresetDimensionWire[])
    : [];

  const mappedDimensions: readonly PresetDimension[] = rawDimensions.map(mapDimensionFromWire);

  return {
    id: wire.id,
    title: wire.title,
    description: wire.description,
    authorUserId: wire.authorUserId ?? wire.author_user_id,
    authorName: wire.authorName ?? wire.author_name,
    visibility: wire.visibility,
    courseId: wire.courseId ?? wire.course_id,
    suggestedUserPrompt: wire.suggestedUserPrompt ?? wire.suggested_user_prompt,
    rubricSnapshot: {
      ...rawRubric,
      name: (rawRubric['name'] as string) ?? wire.title,
      dimensions: mappedDimensions
    },
    goldenSetSnapshot: (wire.goldenSetSnapshot ?? wire.golden_set_snapshot) as PresetDetail['goldenSetSnapshot'],
    createdAt: wire.createdAt ?? wire.created_at
  };
}

function mapClonedRubricFromWire(wire: ClonedRubricWire): ClonedRubricResult {
  return {
    id: wire.id,
    familyId: wire.familyId ?? wire.family_id,
    version: wire.version,
    name: wire.name,
    state: wire.state,
    revision: wire.revision,
    rubricKind: wire.rubricKind ?? wire.rubric_kind,
    userPrompt: wire.userPrompt ?? wire.user_prompt,
    customDimensions: (wire.customDimensions ?? wire.custom_dimensions ?? []).map(mapDimensionFromWire)
  };
}

@Injectable({ providedIn: 'root' })
export class PresetApiService {
  private readonly http = inject(HttpClient);
  private readonly base = `${environment.baseUrl}/evaluation-presets`;

  /**
   * Listar plantillas comunitarias con paginación y filtros opcionales.
   * Endpoint: GET /api/llm/evaluation-presets?q=&course_id=&page=&size=
   */
  listPresets(params?: {
    q?: string;
    courseId?: string;
    page?: number;
    size?: number;
  }): Observable<PresetPage> {
    let httpParams = new HttpParams();
    if (params?.q?.trim()) {
      httpParams = httpParams.set('q', params.q.trim());
    }
    if (params?.courseId?.trim()) {
      httpParams = httpParams.set('course_id', params.courseId.trim());
    }
    if (typeof params?.page === 'number') {
      httpParams = httpParams.set('page', params.page.toString());
    }
    if (typeof params?.size === 'number') {
      httpParams = httpParams.set('size', params.size.toString());
    }

    return this.http.get<PresetPageWire>(this.base, { params: httpParams }).pipe(
      map((wire) => ({
        items: (wire.items ?? []).map(mapSummaryFromWire),
        total: wire.total ?? 0,
        page: wire.page ?? 0,
        size: wire.size ?? 20
      }))
    );
  }

  /**
   * Obtener detalle completo de un preset por ID.
   * Endpoint: GET /api/llm/evaluation-presets/{id}?course_id=
   */
  getPreset(id: string, courseId?: string): Observable<PresetDetail> {
    let httpParams = new HttpParams();
    if (courseId?.trim()) {
      httpParams = httpParams.set('course_id', courseId.trim());
    }

    return this.http
      .get<PresetDetailWire>(`${this.base}/${id}`, { params: httpParams })
      .pipe(map(mapDetailFromWire));
  }

  /**
   * Publicar una nueva plantilla comunitaria.
   * Endpoint: POST /api/llm/evaluation-presets
   * Requiere encabezado obligatorio Idempotency-Key.
   */
  publishPreset(
    request: PublishPresetRequest,
    idempotencyKey: string = generateUuidV4()
  ): Observable<PresetDetail> {
    const payload = {
      title: request.title,
      description: request.description,
      author_name: request.authorName,
      visibility: request.visibility,
      course_id: request.courseId ?? null,
      source_rubric_version_id: request.sourceRubricVersionId,
      source_golden_set_version_id: request.sourceGoldenSetVersionId ?? null
    };

    const headers = new HttpHeaders({
      'Idempotency-Key': idempotencyKey
    });

    return this.http
      .post<PresetDetailWire>(this.base, payload, { headers })
      .pipe(map(mapDetailFromWire));
  }

  /**
   * Clonar un preset como borrador de rúbrica a un curso especificado.
   * Endpoint: POST /api/llm/evaluation-presets/{id}/clone-to-course/{courseId}
   * Requiere encabezado obligatorio Idempotency-Key.
   */
  clonePresetToCourse(
    presetId: string,
    courseId: string,
    idempotencyKey: string = generateUuidV4()
  ): Observable<ClonedRubricResult> {
    const headers = new HttpHeaders({
      'Idempotency-Key': idempotencyKey
    });

    return this.http
      .post<ClonedRubricWire>(
        `${this.base}/${presetId}/clone-to-course/${courseId}`,
        {},
        { headers }
      )
      .pipe(map(mapClonedRubricFromWire));
  }
}
