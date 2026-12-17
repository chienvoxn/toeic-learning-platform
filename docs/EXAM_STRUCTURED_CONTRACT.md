# Structured TOEIC exam contract v1

## Catalog for React

`GET /ms/v1/contents/exam-sets?page=0&size=20` returns
`{items: ExamSet[], page, size, totalElements, totalPages}`.
`GET /ms/v1/contents/exam-sets/{testId}` returns one ExamSet or 404.

```typescript
type ExamSet = {
  testId: string // UUID
  title: string
  slug: string
  tier: "FREE" | "PRO"
  revision: number
  requiredPlan: "FREE" | "PRO"
  totalQuestions: number
  suggestedMinutes: number
  parts: { part: number; questionCount: number; suggestedMinutes: number }[]
}
```

Catalog access is public. The plan field describes the access requirement.
Assessment checks the learner's entitlement on start. Catalog DTOs include only
published metadata. Archived sets are omitted and return 404 on detail.

## Assessment snapshot

`GET /ms/v1/contents/quizzes/internal/exam-sets/{testId}/snapshot`
requires `X-Service-Key` (403 for a missing or invalid key). Gateway returns 404
for the entire internal prefix. A set without an active publication returns 404.

```typescript
type ExamSnapshot = ExamSet & {
  revisionId: string // UUID
  sections: {
    part: number
    groups: {
      id: string // UUID
      position: number
      kind: string
      documents: {
        id: string // UUID
        position: number
        kind: string
        body: string | null
        altText: string | null
        media: { mediaId: string; contentType: string } | null
      }[]
      questions: {
        id: string // UUID
        examPosition: number
        prompt: string
        choices: Record<string, string>
        correct: "A" | "B" | "C" | "D"
        explanation: string
      }[]
    }[]
  }[]
}
```

Sections are ordered by Part. Group and document positions start at 1 within
their parent. Questions use global positions 1 through 200. Assessment persists
the revision ID, selected structure, answer key and media IDs when starting an
attempt. It excludes answer keys and explanations from pre-grade responses.
Transcript, voices, image prompts and storage paths are omitted from snapshots.
`GET /ms/v1/contents/quizzes/internal/exam-media/{mediaId}` serves bytes for
media belonging to a previously published revision using the same service key.

## Authoring

Writes require Admin or Teacher with `content:write`. Teachers are scoped to
their own sets. Inaccessible sets return 404.

| Method | Path relative to /ms/v1/contents/exam-sets | Result |
| --- | --- | --- |
| POST | /import?dryRun=false | Validate and stage a manifest. Returns `{testId, revisionId, revision, manifestHash, dryRun}`. Dry-run validates without writing and returns null IDs. |
| PUT | /{testId}/revisions/{revision}/assets/{assetRef} | Upload multipart field `file`. Returns `{mediaId, contentType}`. |
| POST | /{testId}/revisions/{revision}/publish | Atomically activate a validated revision. Returns ExamSet. |
| POST | /{testId}/archive | Remove the active revision from catalog and snapshot lookup. Returns 204. |

Import retries for the same slug and revision with the same canonical JSON
SHA-256 return the original IDs. Different content at the same slug and
revision returns 409. Revisions increase monotonically. Publication freezes
structure and media. Archive preserves previously published media for existing
attempts. Publish activates the newest staged revision. Invalid input returns
400. Incomplete media or an invalid lifecycle
transition returns 409.

## Manifest schema

The [JSON Schema](exam-manifest-v1.schema.json) describes the UTF-8 manifest.
Use an original source and record its license. Asset media must match its
declared SHA-256 and may use MP3, PNG or JPEG. Reuse of an assetRef requires
identical asset metadata. Publication additionally checks this blueprint.

| Part | Questions | Groups and required documents | Minutes |
| --- | ---: | --- | ---: |
| 1 | 6 | 6 photo groups, one question with an image and audio | 5 |
| 2 | 25 | 25 item groups, one question with audio and choices A through C | 10 |
| 3 | 39 | 13 conversation groups, three questions and one audio each | 15 |
| 4 | 30 | 10 talk groups, three questions and one audio each | 15 |
| 5 | 30 | 30 item groups, one question each | 15 |
| 6 | 16 | 4 single groups, four questions and one text document each | 10 |
| 7 | 54 | 9 single groups of three, 1 single group of two, 2 double groups of five, 3 triple groups of five | 50 |

Part 6 documents include their four bracketed global question numbers in order.
Part 7 groups have one, two or three documents corresponding to their kind.
All Parts except Part 2 use choices A through D. Part 1 uses the labels
`Statement (A)` through `Statement (D)`. Editorial checks such as difficulty,
language quality and whether prompts reveal answers require human review.
