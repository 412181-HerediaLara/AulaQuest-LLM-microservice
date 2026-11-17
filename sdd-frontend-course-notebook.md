# Software Design Document: Frontend Implementation for `feature/course-notebook`

## 1. Overview

This document describes the frontend changes needed for the `feature/course-notebook` branch to implement the course notebook functionality. The backend (`llm-service`) has been fully implemented with the following API surface under `/api/llm/v1/private/courses/{courseId}/agent/notebook` and related paths.

**Important:** The frontend is a separate Angular repository (monolito Angular 22). This SDD documents the API contracts the frontend must implement.

---

## 2. API Base Path

All notebook-related endpoints follow this base pattern:

```
GET/POST/PUT/DELETE /api/llm/v1/private/courses/{courseId}/agent/notebook
```

Additionally, some endpoints operate on sub-paths:
- `/sources` - own sources management
- `/sources/notes` - own notes management
- `/conversations` - conversation management
- `/labels` - tag management
- `/profile` - professor profile management

All requests must include:
- `traceparent` header (W3C Trace Context) - **mandatory**
- `X-Request-Id` header - **mandatory**
- `Authorization` header with the student's personal key (when applicable)

---

## 3. Endpoint Catalogue

### 3.1. Notebook Information

| Method | Endpoint | Description |
|--------|----------|-------------|
| `GET` | `/api/llm/v1/private/courses/{courseId}/agent/notebook` | Returns info: if notebook is available, remaining questions daily quota, and limits (max own sources, max file bytes, accepted types, max note chars) |

**Response (`InfoView`):**
- `available`: boolean - whether notebook is enabled for the course
- `remaining_questions`: int - questions remaining today
- `daily_quota`: int - daily question quota
- `limits`: `LimitsView` - configuration limits

### 3.2. Sources Management (Own Material)

| Method | Endpoint | Description |
|--------|----------|-------------|
| `GET` | `/api/llm/v1/private/courses/{courseId}/agent/notebook/sources` | Lists own sources (files, links, videos, notes) and course sources, with labels. Returns `SourcesView` with `items` and `labelViews`. |
| `POST` | `/api/llm/v1/private/courses/{courseId}/agent/notebook/sources/files` | Upload a file as own source. Returns `SourceView` with state `queued`. Multipart form with `file` field. |
| `POST` | `/api/llm/v1/private/courses/{courseId}/agent/notebook/sources/links` | Add a link (YouTube or webpage) as own source. Body: `{ "url": "..." }`. Returns `SourceView` with state `queued`. |
| `GET` | `/api/llm/v1/private/courses/{courseId}/agent/notebook/sources/{sourceId}` | Get a specific source details including status, labels, and failure info. |
| `PATCH` | `/api/llm/v1/private/courses/{courseId}/agent/notebook/sources/{sourceId}` | Rename source and/or assign/replace labels. Body: `{ "name": "...", "label_ids": [uuid, ...] }`. |
| `POST` | `/api/llm/v1/private/courses/{courseId}/agent/notebook/sources/{sourceId}/retry` | Retry a failed source. Returns updated `SourceView`. |
| `DELETE` | `/api/llm/v1/private/courses/{courseId}/agent/notebook/sources/{sourceId}` | Delete a own source. |

**`SourceView` model:**
- `identity.id`: UUID - source ID
- `identity.name`: string - visible name
- `identity.origin`: "course" | "own" - source origin
- `identity.kind`: "file" | "link" | "video" | "note" | "other" - source kind
- `placement.unit`: string | null - course unit (for course sources)
- `placement.contentId`: string | null - course content ID (for course sources)
- `status.state`: "queued" | "running" | "ready" | "failed" - current state
- `status.labels`: string[] - assigned labels
- `status.failure`: `{ message: string, retryable: boolean }` - failure details (if any)
- `status.generated`: boolean - whether this is a note generated from a summary

### 3.3. Notes Management (Own Notes)

| Method | Endpoint | Description |
|--------|----------|-------------|
| `POST` | `/api/llm/v1/private/courses/{courseId}/agent/notebook/sources/notes` | Create a new note. Body: `{ "title": "...", "content": "...", "format": "txt"|"md"|"html" }`. Returns `SourceView` with state `queued`. |
| `GET` | `/api/llm/v1/private/courses/{courseId}/agent/notebook/sources/notes/{sourceId}` | Get a note's content for editing. Returns `NoteView` with `id`, `title`, `content`, `format`, `state`, `labels`, `failure`. |
| `PUT` | `/api/llm/v1/private/courses/{courseId}/agent/notebook/sources/notes/{sourceId}` | Update a note. Body: `{ "title": "...", "content": "...", "format": "txt"|"md"|"html" }`. If text/format changes: returns `202 Accepted` with source in queue. If only title changes: returns `200 OK`. |

**`NoteRequest` model:**
- `title`: string (max 255 chars, required, non-blank)
- `content`: string (required, non-blank)
- `format`: "txt" | "md" | "html" (required)

**`NoteView` model:**
- `id`: UUID - note ID
- `title`: string - note title
- `content`: string - note text as written
- `format`: "txt" | "md" | "html"
- `state`: "queued" | "running" | "ready" | "failed"
- `labels`: string[] - assigned labels
- `failure`: `{ message: string, retryable: boolean }` - failure details

### 3.4. Conversations Management

| Method | Endpoint | Description |
|--------|----------|-------------|
| `GET` | `/api/llm/v1/private/courses/{courseId}/agent/notebook/conversations` | List all conversations for the student. Most recent first. Default (implicit) conversation is NOT in the list. |
| `POST` | `/api/llm/v1/private/courses/{courseId}/agent/notebook/conversations` | Create a new conversation. Body: `{ "title": "..." }`. Returns created conversation with `201 Created`. |
| `PATCH` | `/api/llm/v1/private/courses/{courseId}/agent/notebook/conversations/{conversationId}` | Rename a conversation. Body: `{ "title": "..." }`. |
| `DELETE` | `/api/llm/v1/private/courses/{courseId}/agent/notebook/conversations/{conversationId}` | Delete a conversation and all its messages. Returns `204 No Content`. |

**`ConversationView` model:**
- `id`: UUID
- `title`: string
- `createdAt`: ISO date-time
- `updatedAt`: ISO date-time

**`ConversationRequest` model:**
- `title`: string (required, non-blank, max 120 chars)

### 3.5. Labels Management

| Method | Endpoint | Description |
|--------|----------|-------------|
| `GET` | `/api/llm/v1/private/courses/{courseId}/agent/notebook/labels` | List all labels for the student. |
| `POST` | `/api/llm/v1/private/courses/{courseId}/agent/notebook/labels` | Create a new label. Body: `{ "name": "...", "color": "..." }` (color optional). Returns created `LabelView`. |
| `PATCH` | `/api/llm/v1/private/courses/{courseId}/agent/notebook/labels/{labelId}` | Update a label name and/or color. Body: `{ "name": "...", "color": "..." }`. |
| `DELETE` | `/api/llm/v1/private/courses/{courseId}/agent/notebook/labels/{labelId}` | Delete a label. |

**`LabelView` model:**
- `id`: UUID
- `name`: string
- `color`: string | null - hex color code or null

**`CreateLabelRequest` model:**
- `name`: string (required, non-blank, max 60 chars)
- `color`: string (optional, max 16 chars)

**`UpdateLabelRequest` model:**
- `name`: string (optional, max 60 chars)
- `color`: string (optional, max 16 chars)

### 3.6. Professor Profile (Student-customizable)

| Method | Endpoint | Description |
|--------|----------|-------------|
| `GET` | `/api/llm/v1/private/courses/{courseId}/agent/notebook/profile` <br>or<br>`/api/llm/v1/private/courses/{courseId}/agent/notebook/conversations/{conversationId}/profile` | Get the effective professor profile that applies to the student. Returns `ProfileView` with options and limits. The profile can be from conversation, default, or system source. |
| `PUT` | Same paths as GET | Save a new professor profile. Body: `ProfileRequest`. |
| `DELETE` | Same paths as GET | Reset profile to inherit from default/system. Returns `204 No Content`. |

**`ProfileRequest` model:**
- `displayName`: string (optional, max 40 chars, regex: `[\\p{L}\\p{N} .'-]*`)
- `tone`: "friendly" | "formal" | "encouraging" | "direct" (required, enum)
- `teachingStyle`: "step_by_step" | "examples" | "analogies" | "socratic" (required, enum)
- `depth`: "basic" | "intermediate" | "advanced" (required, enum)
- `answerLength`: "brief" | "normal" (required, enum)
- `instructions`: string (optional, max 300 chars)
- `saveAsDefault`: boolean - if true, saves as default course profile

**`ProfileView` model:**
- `displayName`: string - current display name
- `tone`: string - wired tone value
- `teachingStyle`: string - wired teaching style value
- `depth`: string - wired depth value
- `answerLength`: string - wired answer length value
- `instructions`: string - current instructions
- `source`: "conversation" | "default" | "system" - where the profile comes from
- `options`: `OptionsView` - the full catalog of options
- `limits`: `LimitsView` - max name chars (40), max instructions chars (300)

**`OptionsView` model:**
- `tone`: string[] - all tone enum values wired
- `teachingStyle`: string[] - all teaching style enum values wired
- `depth`: string[] - all depth enum values wired
- `answerLength`: string[] - all answer length enum values wired

**`LimitsView` model (static):**
- `maxNameChars`: 40
- `maxInstructionsChars`: 300

### 3.7. Question Asking (Chat Messages)

| Method | Endpoint | Description |
|--------|----------|-------------|
| `POST` | `/api/llm/v1/private/courses/{courseId}/agent/notebook/messages` | Send a question with selected sources. Body: `AgentChatController.Question`. Includes `text`, `documentIds` (course source IDs), `ownSourceIds` (own source IDs), `conversationId` (optional). Returns `TurnView` with `question` and `reply` message views. |

**`Question` model (from `AgentChatController`):**
- `text`: string - the question text
- `documentIds`: UUID[] - course source IDs to use
- `ownSourceIds`: UUID[] - own source IDs to use
- `conversationId`: UUID (optional) - conversation identifier

**`TurnView` model:**
- `question`: `MessageView` - the question that was sent
- `reply`: `MessageView` - the agent's response

**`MessageView` model:**
- `id`: UUID
- `kind`: string - message kind (e.g., "text", "summary")
- `role`: "user" | "assistant"
- `content`: string - message content
- `citations`: any[] - citations/reference info
- `generated`: boolean - whether generated from summary
- `sourceOrigin`: "course" | "own" - source origin of citations

### 3.8. Message History

| Method | Endpoint | Description |
|--------|----------|-------------|
| `GET` | `/api/llm/v1/private/courses/{courseId}/agent/notebook/messages` | Get message history. Optional `conversation_id` query param. Returns `ChatView` with `isNewConversation` boolean and `messages` list. |

**`ChatView` model:**
- `isNewConversation`: boolean - whether this is a new (implicit) conversation
- `messages`: `MessageView[]` - list of messages in chronological order

### 3.9. Question Cancellation

| Method | Endpoint | Description |
|--------|----------|-------------|
| `POST` | `/api/llm/v1/private/courses/{courseId}/agent/notebook/questions/{idempotencyKey}/cancel` | Cancel a question that's currently being processed. Uses the idempotency key that was sent with the original `POST /messages`. Returns `204 No Content` if cancelled or already cancelled. Returns `409 LLM_NOTEBOOK_TURN_ALREADY_COMPLETED` if the turn already ended. Returns `409 LLM_NOTEBOOK_TURN_CANCELLED` if trying to reuse a cancelled key. |

**Idempotency key:** UUID sent via `Idempotency-Key` header (or generated server-side if not provided). The client must store and reuse this key to enable cancellation.

---

## 4. Error Handling (RFC 7807 / ProblemDetail)

All endpoints return RFC 7807 `ProblemDetail` on error. Key error codes relevant to notebook:

| Status | Code | Meaning |
|--------|------|---------|
| 400 | `LLM_AGENT_GUARDRAIL_BLOCKED` | Validation blocked (invalid tone, name with special chars, too-long texts) |
| 404 | `LLM_NOTEBOOK_SOURCE_NOT_FOUND` | Source doesn't exist, belongs to another student, or conversation doesn't exist |
| 409 | `LLM_NOTEBOOK_TURN_ALREADY_COMPLETED` | Turn already ended, can't cancel |
| 409 | `LLM_NOTEBOOK_TURN_CANCELLED` | Trying to reuse a cancelled idempotency key |
| 409 | `LLM_NOTEBOOK_SOURCE_LIMIT_REACHED` | User has reached max own sources limit |
| 422 | `LLM_NOTEBOOK_UNSUPPORTED_SOURCE` | Unsupported source format or too short for note |
| 413 | `LLM_NOTEBOOK_FILE_TOO_LARGE` | File exceeds `maxFileBytes` limit |
| 409 | `LLM_NOTEBOOK_SOURCE_NOT_RETRYABLE` | Failed source can't be retried |

All error responses include:
- `type`: URI identifying the problem type
- `title`: short human-readable title
- `status`: HTTP status code
- `detail`: human-readable explanation
- `instance`: URI identifying the specific instance of the problem

---

## 5. Tracing & Correlation

All requests **must** propagate these headers for distributed tracing:

| Header | Description |
|--------|-------------|
| `traceparent` | W3C Trace Context mandatory |
| `X-Request-Id` | Unique request identifier mandatory |
| `X-Organization-Id` | Organization identifier (for multi-org setups) |

The frontend must ensure these headers are included in **every** API call to the backend.

---

## 6. Authentication & Authorization

- **Students** must be active in the course (`courseId`) to access notebook endpoints
- Endpoints are protected by Spring Security with these logical roles:
  - `llm.conversation.read` - for GET operations (viewing sources, conversations, profile)
  - `llm.conversation.write` - for POST/PUT/DELETE operations (creating, modifying, deleting)
- The backend validates that the student is enrolled in the specified course cohort
- Personal keys (`student-ai-keys`) may be required for certain operations - check `llm.student-keys.enabled` flag

---

## 7. State Management & Polling

The notebook uses asynchronous processing for sources and notes:

- **Upload/Link creation**: Returns `202 Accepted` immediately; client must poll `GET /sources/{sourceId}` or `GET /sources` to check status
- **Note creation/update**: Returns `202 Accepted`; client must poll to see when state becomes `ready`
- **Polling pattern**: Poll `GET /sources` or `GET /sources/{sourceId}` every 2-3 seconds until state is `ready` or `failed`
- **Maximum retries**: Sources have a `retry` endpoint; after failures, `failure.retryable` indicates if retry is possible

---

## 8. What the Frontend Needs to Implement

Based on the backend API, the frontend Angular application needs to implement the following capabilities:

### 8.1. Core Notebook View
- Display notebook availability status
- Show remaining questions and daily quota
- Limits configuration display

### 8.2. Source Management Component
- Upload files as own sources
- Add links (YouTube/webpages) as own sources
- View source list with status indicators
- View individual source details
- Rename sources
- Assign/change labels
- Retry failed sources
- Delete sources

### 8.3. Note Management Component
- Create new notes (title, content, format selector: txt/md/html)
- View notes in editor
- Update notes (title-only vs content changes)
- Delete notes

### 8.4. Conversation Management
- List existing conversations
- Create new conversations
- Rename conversations
- Delete conversations
- Switch between conversations

### 8.5. Labels Management
- List labels
- Create new labels
- Update labels
- Delete labels

### 8.6. Professor Profile Customization
- View current profile (tone, teaching style, depth, answer length, instructions)
- Edit profile fields
- Save as default profile
- Reset to system default

### 8.7. Question Interface
- Text input for questions
- Source selection (course sources + own sources with checkboxes)
- Conversation selector (if multiple conversations exist)
- Send question with idempotency key
- Display agent response with citations
- Cancel in-progress questions
- View message history

### 8.7. Error Handling UI
- Display RFC 7807 error information user-friendly
- Handle specific error codes (404, 409, 413, 422, 400)
- Show appropriate error banners/tooltips

### 8.8. Tracing Header Propagation
- Automatically add `traceparent` and `X-Request-Id` to all HTTP requests
- Generate or preserve request IDs across API calls

---

## 9. Open Questions / Pending Frontend Decisions

1. **State Management Library**: Will the frontend use NgRx, Signals, or another state management approach? The notebook state (sources, notes, conversation selection) needs careful management.

2. **Upload Component**: The file upload uses multipart/form-data. Need to decide how to integrate with Angular's `HttpClient` and file upload strategy.

3. **Polling Strategy**: Optimal polling interval for source/note status checking. Consider using WebSockets if available (currently the backend uses `SKIP LOCKED` polling pattern).

4. **Responsive Design**: The notebook UI needs to work across desktop and tablet sizes, especially for the editor (notes) and source selection panels.

5. **Accessibility**: The note editor and source selection components need to meet WCAG 2.1 AA requirements.

6. **Offline Support**: Consider whether the notebook should work offline (likely not, given the AI model dependency).

---

## 10. Migration / Version Considerations

The backend API has evolved across versions. The current implementation (based on OpenAPI 4.102.0) includes:

- V4.85.0: Notebook F1 - basic chat with sources
- V4.86.0: Notebook F2 - own sources (files, links, videos)
- V4.87.0: Notebook F3 - combined retrieval, citations, tags
- V4.88.0: Notebook F4 - multiple conversations
- V4.89.0: Notebook F5 - multiple conversations (expanded)
- V4.90.0: Credit economy changes (affects student access)
- V4.91.0 - V4.102.0: Numerous additions (summaries, notes, profiles, cancellation, etc.)

The frontend should be designed to handle gracefully any deprecation of older fields or endpoints as the backend continues to evolve.

---

## 11. Related Documentation

- `docs/contracts/llm-service.openapi.yaml` - Canonical HTTP API contract
- `AGENTS.md` - Operational guidelines for the `llm-service` microservice
- `docs/02-arquitectura-y-plataforma/04-estructura-del-backend.md` - Backend architecture
- `docs/09-flujo-de-trabajo-del-equipo/01-gitflow.md` - Git flow and branching strategy