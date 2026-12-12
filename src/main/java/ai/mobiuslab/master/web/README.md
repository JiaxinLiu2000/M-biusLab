# master.web

- `ProjectController` (`/api/projects`): create/list/get projects, conversation messages (`GET|POST /{id}/messages`), multipart uploads, design draft/update/approve, agents, council decisions and the long-press deploy.

Thin adapter over `ProjectService` and `MasterDeployer`; no business logic here.
