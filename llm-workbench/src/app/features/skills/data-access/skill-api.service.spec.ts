import { provideHttpClient } from '@angular/common/http';
import { SUPPRESS_PROBLEM_BANNER } from '../../../core/http/problem-detail.interceptor';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';

import type {
  AttachSkillVersionsRequest,
  CloneSkillLegacyRequest,
  CloneSkillVersionRequest,
  ContextBudgetEstimate,
  CourseSkillAttachment,
  CreateSkillRequest,
  CreateSkillVersionRequest,
  EvaluatorSkillSummary,
  EvaluatorSkillVersion,
  SkillTransitionRequest,
  UpdateSkillMetadataRequest
} from '../models/skill.models';
import { EvaluatorSkillApiService } from './skill-api.service';

describe('EvaluatorSkillApiService', () => {
  let service: EvaluatorSkillApiService;
  let controller: HttpTestingController;

  const mockSkillSummary: EvaluatorSkillSummary = {
    skillKey: 'rubric-checker',
    name: 'Verificador de Rúbrica',
    description: 'Valida estructura de rúbricas',
    toolType: 'validator',
    isActive: true,
    tags: ['evaluacion', 'rubrica'],
    isFavorite: false
  };

  const mockSkillVersion: EvaluatorSkillVersion = {
    skillVersionId: 'ver-1',
    artifactId: 'art-1',
    skillKey: 'rubric-checker',
    name: 'Verificador de Rúbrica',
    description: 'Valida estructura de rúbricas',
    version: 1,
    state: 'AVAILABLE',
    contentHash: 'hash123',
    contentMarkdown: '# Prompt'
  };

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), EvaluatorSkillApiService]
    });
    service = TestBed.inject(EvaluatorSkillApiService);
    controller = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    controller.verify();
  });

  it('1. getCatalog realiza GET a /evaluator-skills con y sin tag', () => {
    let resultWithoutTag: readonly EvaluatorSkillSummary[] | undefined;
    service.getCatalog().subscribe((res) => {
      resultWithoutTag = res;
    });

    const req1 = controller.expectOne((r) => r.url.endsWith('/evaluator-skills'));
    expect(req1.request.method).toBe('GET');
    req1.flush({ items: [mockSkillSummary] });
    expect(resultWithoutTag).toEqual([mockSkillSummary]);

    let resultWithTag: readonly EvaluatorSkillSummary[] | undefined;
    service.getCatalog('evaluacion').subscribe((res) => {
      resultWithTag = res;
    });

    const req2 = controller.expectOne((r) => r.url.includes('/evaluator-skills?tag=evaluacion'));
    expect(req2.request.method).toBe('GET');
    req2.flush([mockSkillSummary]);
    expect(resultWithTag).toEqual([mockSkillSummary]);
  });

  it('2. getSkillVersions realiza GET a /evaluator-skills/{skillKey}/versions', () => {
    let versions: readonly EvaluatorSkillVersion[] | undefined;
    service.getSkillVersions('rubric-checker').subscribe((res) => {
      versions = res;
    });

    const req = controller.expectOne((r) =>
      r.url.endsWith('/evaluator-skills/rubric-checker/versions')
    );
    expect(req.request.method).toBe('GET');
    req.flush({ items: [mockSkillVersion] });
    expect(versions).toEqual([mockSkillVersion]);
  });

  it('2b. getSkillVersions en modo silencioso evita el banner global; por defecto lo permite', () => {
    service.getSkillVersions('rubric-checker', true).subscribe();
    const quiet = controller.expectOne((r) => r.url.endsWith('/evaluator-skills/rubric-checker/versions'));
    expect(quiet.request.context.get(SUPPRESS_PROBLEM_BANNER)).toBe(true);
    quiet.flush([]);

    service.getSkillVersions('rubric-checker').subscribe();
    const loud = controller.expectOne((r) => r.url.endsWith('/evaluator-skills/rubric-checker/versions'));
    expect(loud.request.context.get(SUPPRESS_PROBLEM_BANNER)).toBe(false);
    loud.flush([]);
  });

  it('3. getSkillVersionContent realiza GET a /evaluator-skill-versions/{id}/content', () => {
    let version: EvaluatorSkillVersion | undefined;
    service.getSkillVersionContent('ver-1').subscribe((res) => {
      version = res;
    });

    const req = controller.expectOne((r) =>
      r.url.endsWith('/evaluator-skill-versions/ver-1/content')
    );
    expect(req.request.method).toBe('GET');
    req.flush(mockSkillVersion);
    expect(version).toEqual(mockSkillVersion);
  });

  it('4. createSkill realiza POST a /evaluator-skills', () => {
    const payload: CreateSkillRequest = {
      name: 'Nueva Skill',
      contentMarkdown: '# Guía'
    };

    service.createSkill(payload).subscribe();

    const req = controller.expectOne((r) => r.url.endsWith('/evaluator-skills'));
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual(payload);
    req.flush(mockSkillVersion);
  });

  it('5. createSkillVersion realiza POST a /evaluator-skills/{skillKey}/versions', () => {
    const payload: CreateSkillVersionRequest = {
      contentMarkdown: '# Nueva version'
    };

    service.createSkillVersion('rubric-checker', payload).subscribe();

    const req = controller.expectOne((r) =>
      r.url.endsWith('/evaluator-skills/rubric-checker/versions')
    );
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual(payload);
    req.flush(mockSkillVersion);
  });

  it('6. transitionVersion realiza POST a /evaluator-skill-versions/{id}/transitions', () => {
    const payload: SkillTransitionRequest = {
      target: 'ARCHIVED',
      reason: 'Obsoleta'
    };

    service.transitionVersion('ver-1', payload).subscribe();

    const req = controller.expectOne((r) =>
      r.url.endsWith('/evaluator-skill-versions/ver-1/transitions')
    );
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual(payload);
    req.flush({ ...mockSkillVersion, state: 'ARCHIVED' });
  });

  it('7. updateMetadata realiza PATCH a /evaluator-skills/{skillKey} con header If-Match opcional', () => {
    const payload: UpdateSkillMetadataRequest = {
      name: 'Nombre Editado',
      description: 'Nueva descripción'
    };

    service.updateMetadata('rubric-checker', payload, 'rev-3').subscribe();

    const req = controller.expectOne((r) =>
      r.url.endsWith('/evaluator-skills/rubric-checker')
    );
    expect(req.request.method).toBe('PATCH');
    expect(req.request.headers.get('If-Match')).toBe('rev-3');
    expect(req.request.body).toEqual(payload);
    req.flush(mockSkillVersion);
  });

  it('8. cloneVersion realiza POST a /evaluator-skill-versions/{id}/clones', () => {
    const payload: CloneSkillVersionRequest = {
      targetSkillKey: 'cloned-key'
    };

    service.cloneVersion('ver-1', payload).subscribe();

    const req = controller.expectOne((r) =>
      r.url.endsWith('/evaluator-skill-versions/ver-1/clones')
    );
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual(payload);
    req.flush({ ...mockSkillVersion, skillKey: 'cloned-key' });
  });

  it('9. cloneLegacy realiza POST a /evaluator-skills/{skillKey}/clones', () => {
    const payload: CloneSkillLegacyRequest = {
      newSkillKey: 'legacy-key',
      newName: 'Legacy Name'
    };

    service.cloneLegacy('rubric-checker', payload).subscribe();

    const req = controller.expectOne((r) =>
      r.url.endsWith('/evaluator-skills/rubric-checker/clones')
    );
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual(payload);
    req.flush({});
  });

  it('10. attachVersions y getCourseSkills y updateCourseSkills manejan skills del curso', () => {
    const attachPayload: AttachSkillVersionsRequest = {
      skillVersionIds: ['ver-1', 'ver-2']
    };

    service.attachVersions('course-1', attachPayload).subscribe();
    const reqAttach = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-1/evaluator-skill-attachments')
    );
    expect(reqAttach.request.method).toBe('POST');
    expect(reqAttach.request.body).toEqual(attachPayload);
    reqAttach.flush([mockSkillVersion]);

    const mockAttachment: CourseSkillAttachment = {
      skillKey: 'rubric-checker',
      name: 'Verificador',
      description: 'Desc',
      version: 1,
      isActive: true,
      tags: [],
      isFavorite: false
    };

    let courseSkills: readonly CourseSkillAttachment[] | undefined;
    service.getCourseSkills('course-1').subscribe((res) => {
      courseSkills = res;
    });
    const reqGet = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-1/evaluator-skills')
    );
    expect(reqGet.request.method).toBe('GET');
    reqGet.flush({ items: [mockAttachment] });
    expect(courseSkills).toEqual([mockAttachment]);

    service.updateCourseSkills('course-1', ['rubric-checker']).subscribe();
    const reqUpdate = controller.expectOne((r) =>
      r.url.endsWith('/courses/course-1/evaluator-skills')
    );
    expect(reqUpdate.request.method).toBe('PUT');
    expect(reqUpdate.request.body).toEqual({ activeSkillKeys: ['rubric-checker'] });
    reqUpdate.flush(null);
  });

  it('11. estimateContext y setFavorite realizan llamadas a sus respectivos endpoints', () => {
    const estimatePayload: Readonly<Record<string, string>> = { prompt: 'Evaluar' };
    const mockEstimate: ContextBudgetEstimate = {
      model: 'gpt-4o',
      estimatedTokens: 150,
      limitTokens: 4000,
      components: { prompt: 150 },
      exactTokenizer: true,
      withinLimit: true
    };

    let estimateResult: ContextBudgetEstimate | undefined;
    service.estimateContext('gpt-4o', estimatePayload).subscribe((res) => {
      estimateResult = res;
    });

    const reqEstimate = controller.expectOne((r) =>
      r.url.includes('/evaluator-skill-context/estimate?model=gpt-4o')
    );
    expect(reqEstimate.request.method).toBe('POST');
    expect(reqEstimate.request.body).toEqual(estimatePayload);
    reqEstimate.flush(mockEstimate);
    expect(estimateResult).toEqual(mockEstimate);

    // Favorite: PUT si true, DELETE si false
    service.setFavorite('rubric-checker', true).subscribe();
    const reqFavPut = controller.expectOne((r) =>
      r.url.endsWith('/evaluator-skills/rubric-checker/favorite')
    );
    expect(reqFavPut.request.method).toBe('PUT');
    reqFavPut.flush(null);

    service.setFavorite('rubric-checker', false).subscribe();
    const reqFavDel = controller.expectOne((r) =>
      r.url.endsWith('/evaluator-skills/rubric-checker/favorite')
    );
    expect(reqFavDel.request.method).toBe('DELETE');
    reqFavDel.flush(null);
  });

  it('12. devuelve [] cuando las respuestas paginadas no traen items', () => {
    let catalog: readonly EvaluatorSkillSummary[] | undefined;
    service.getCatalog().subscribe((res) => (catalog = res));
    controller.expectOne((r) => r.url.endsWith('/evaluator-skills')).flush({});
    expect(catalog).toEqual([]);

    let versions: readonly EvaluatorSkillVersion[] | undefined;
    service.getSkillVersions('rubric-checker').subscribe((res) => (versions = res));
    controller
      .expectOne((r) => r.url.endsWith('/evaluator-skills/rubric-checker/versions'))
      .flush({});
    expect(versions).toEqual([]);

    let courseSkills: readonly CourseSkillAttachment[] | undefined;
    service.getCourseSkills('course-1').subscribe((res) => (courseSkills = res));
    controller.expectOne((r) => r.url.endsWith('/courses/course-1/evaluator-skills')).flush({});
    expect(courseSkills).toEqual([]);
  });

  it('13. updateMetadata omite If-Match cuando no se provee revisión', () => {
    service.updateMetadata('rubric-checker', { name: 'Sin concurrencia' }).subscribe();

    const req = controller.expectOne((r) => r.url.endsWith('/evaluator-skills/rubric-checker'));
    expect(req.request.method).toBe('PATCH');
    expect(req.request.headers.has('If-Match')).toBe(false);
    req.flush(mockSkillVersion);
  });
});
