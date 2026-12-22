# MediaPilot Bot

A Windows-hosted project agent for the MediaPilot Android repository.

## Communication channels

- **Telegram** is the immediate notification channel for build events, task outcomes, blockers and APK artifact links.
- **GitHub project state** is the durable handoff channel. ChatGPT can review the latest state when the user opens the conversation and asks it to inspect the repository.
- The bot cannot push messages into an already-open ChatGPT conversation or wake ChatGPT Go in the background. Reports therefore include a copy-ready ChatGPT review brief.

## Operating model

1. Poll GitHub Actions and recent commits.
2. Record workflow status, job failures and available APK artifacts.
3. Maintain a durable local SQLite journal and publish sanitized project state to this repository.
4. Select one small task from an explicitly maintained backlog.
5. Execute the task in a dedicated bot worktree/branch, run local checks, and push a task branch.
6. Verify GitHub Actions and acceptance criteria before marking the task complete.
7. Send a Telegram report and update the GitHub state.
8. Repeat while the Windows host is online.

## Safety policy

- Never push autonomous work directly to `main`.
- Use `bot/task-<id>` branches and pull requests for code changes.
- Never merge PRs automatically.
- Never modify GitHub secrets, tokens, signing credentials, or release credentials.
- Never delete user data, repository history, branches, or artifacts as routine cleanup.
- Keep credentials only in local environment variables or an OS-protected secret store. Never write secrets to GitHub state or logs.
- Cap retries (default: two attempts per task), then report a blocker instead of looping.
- Require explicit user approval for dependency upgrades, signing/release changes, permission changes, destructive operations, and changes to the safety policy.

## Local components

- Python 3.11+
- Git
- Ollama with a small quantized coding/instruct model (CPU-first on the i5-7400 host)
- SQLite for durable local state
- Telegram Bot API for notifications
- GitHub API for repository and Actions monitoring

## Initial rollout

**Phase 1 — monitor and report:** GitHub Actions polling, artifact discovery, Telegram notifications and GitHub state publishing. No code edits.

**Phase 2 — assisted task execution:** task branch creation, local tests, patch generation and PR creation. Keep automatic merge disabled.

**Phase 3 — bounded autonomy:** allow small, explicitly scoped tasks to be implemented and pushed to task branches after tests pass. Preserve retry caps and approval gates.

## Project-state contract

The bot publishes:
- `bot-state/PROJECT_STATUS.md` — human-readable status and ChatGPT handoff.
- `bot-state/state.json` — machine-readable current state.
- `bot-state/reports/` — concise run reports, with no secrets or private logs.

Do not publish raw environment files, access tokens, private user data, or unredacted logs.
