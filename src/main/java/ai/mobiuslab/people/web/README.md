# ai.mobiuslab.people.web

REST API `/api/researchers` (`ResearcherController`), thin over `ResearcherService`.

| Method | Path | Body / result |
|---|---|---|
| GET | `/api/researchers` | list `Researcher {id, displayName, role, description, preferences, lastSeenAt, createdAt}` |
| GET | `/api/researchers/me` | researcher of the `X-Mobius-Researcher` header (default `user`) |
| GET | `/api/researchers/{id}` | one researcher or 404 |
| POST | `/api/researchers` | `{id, displayName, role, description, preferences}` → upsert (actor = calling researcher) |

Related: `GET /api/projects/{id}/messages?after=&researcherId=` returns one researcher's thread (their messages and
the replies to them); `POST /api/projects/{id}/messages` stores the caller's researcher id.
