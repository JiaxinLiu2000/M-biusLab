# evolution.web

REST controllers of the evolution module.

- `EvolutionController` (`/api/evolution`): `POST /start`, `POST /runs/{runId}/stop`, `GET /runs/{runId}`, `GET /{goalId}/tree`, `GET /{goalId}/decisions`, `POST /{goalId}/final`, `GET|POST /{goalId}/objectives`.
- `TeamEvolutionController` (`/api/evolution/team`): `POST /start`, `POST /runs/{runId}/stop`, `GET /{goalId}/decisions`.

Thin adapters over `EvolutionEngine` / `TeamEvolutionEngine` / `ObjectiveService`; user actions act as `Actor.USER`.
