# conversation

Chat, tasks, decisions, activity, the safety officer and the halt overlay.

| File | Registers / provides |
|---|---|
| `Chat.tsx` | panel `chat`: per-researcher threads (+ "Whole team" merged view, new thread, thread history), markdown-light messages (`Markdown.tsx`), streaming reveal for new master/chat-module replies, triage tag, composer bound to `ui.chatDraft`, attachments (`POST /api/projects/{id}/uploads`; disabled with a "create a project first" hint until a project exists), Draft design / Run preparation with inline critique/alternatives/pilots/predictions cards (`/prep`), `<LongPressButton>` deploy control (1.5 s) then a locked-criteria summary |
| `Researchers.tsx` | slot `topbar-extra`: researcher chip + switcher (name, role, machine, last seen); hides the shell's plain researcher select |
| `Tasks.tsx` | panel `tasks`: done (check, muted), failed (alert cross), new (outlined "new", entrance), struck (strikethrough → replacement); original-plan progress; "Since you were away" from `GET /api/tasks/{board}/events?after=` |
| `Decisions.tsx` | panel `decisions`: open decisions by kind (device consent, halt, evolution stall, UI extension with `screenshotUrl` thumbnail), option buttons, answered history |
| `Activity.tsx` | panel `activity`: `monitorEvents` feed, agent/type filters, grouped by trace |
| `Safety.tsx` | slot `safety`: officer button (calm/watching/warning/halted), WARN toasts "Safety officer → master", drawer with chat (`/api/safety/chat`), incidents, policy, manual halt |
| `Halt.tsx` | slot `halt`: caution-tape frame, blocked content, incident card with Roll back / Resume / Keep halted (`POST /api/safety/halt/{id}/decide`), fade-out on resume |

## Design tokens
- Role tiles: master `--kind-master`, chat module `--kind-agent`, researchers `--kind-person`; decisions tile `--warn`. Safety/halt keep `--alert`.
