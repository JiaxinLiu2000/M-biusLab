# conversation

Chat, tasks, decisions, activity, the safety officer and the halt overlay.

| File | Registers / provides |
|---|---|
| `Chat.tsx` | panel `chat`: per-researcher threads (+ "Whole team" merged view, new thread, thread history), markdown-light messages (`Markdown.tsx`), streaming reveal for new master/chat-module replies, triage tag, composer bound to `ui.chatDraft`, attachments (`POST /api/projects/{id}/uploads`), Draft design / Run preparation with inline critique/alternatives/pilots/predictions cards (`/prep`, or `design.body` in demo), `<LongPressButton demoId="deploy">` (1.5 s) then a locked-criteria summary |
| `Researchers.tsx` | slot `topbar-extra`: researcher chip + switcher (name, role, machine, last seen); hides the shell's plain researcher select |
| `Tasks.tsx` | panel `tasks`: done (check, muted), failed (alert cross), new (outlined "new", entrance), struck (strikethrough → replacement); original-plan progress; "Since you were away" from `GET /api/tasks/{board}/events?after=` (demo: derived from item styles) |
| `Decisions.tsx` | panel `decisions`: open decisions by kind (device consent, halt, evolution stall, UI extension with `screenshotUrl` thumbnail), option buttons, answered history |
| `Activity.tsx` | panel `activity`: `monitorEvents` feed, agent/type filters, grouped by trace |
| `Safety.tsx` | slot `safety`: officer button (calm/watching/warning/halted), WARN toasts "Safety officer → master", drawer with chat (`/api/safety/chat`), incidents, policy, manual halt |
| `Halt.tsx` | slot `halt`: caution-tape frame, blocked content, incident card with Roll back / Resume / Keep halted (`POST /api/safety/halt/{id}/decide`), fade-out on resume |

## Film hooks (`data-demo-id`)
`chat-composer`, `chat-send`, `chat-attach`, `chat-new-thread`, `chat-history`, `chat-team`, `prep-draft`, `prep-run`, `prep-cards`,
`deploy`, `criteria-locked`, `researcher-switcher`, `researcher-<id>`, `task-<id>` (+ `data-style`), `tasks-since-away`,
`decision-<id>`, `decision-<id>-<option-slug>`, `safety-button`, `safety-toast`, `safety-chat-input`, `safety-halt-project`,
`safety-halt-confirm`, `incident-card`, `incident-rollback`, `incident-resume`, `incident-keep`, `incident-reopen`.
`window.mobiusSafety.open('chat' | 'incidents' | 'policy')` / `.close()` drive the officer drawer.

Screenshots: `node .shots/conversation/shoot.mjs` (from `frontend/`).

## Design tokens
- Role tiles: master `--kind-master`, chat module `--kind-agent`, researchers `--kind-person`; decisions tile `--warn`. Safety/halt keep `--alert`.
