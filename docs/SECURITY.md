# Security model

This describes what EngiLoop protects, how it does so, and where the limits are (spec 22).

## What is protected, and how

| Asset | Protection |
|---|---|
| **Local engine API** | The engine binds to `127.0.0.1` on a random port. It needs a fresh random 96-bit password, created at every start. Only HTTP to this device is allowed (`network_security_config.xml`); every other connection must use HTTPS. |
| **Provider API keys and OAuth tokens** | They are held by the OpenCode engine's own credential store under `files/home` in the app sandbox. They are excluded from cloud backup and from device-to-device transfer (`data_extraction_rules.xml`). EngiLoop never decodes the `value` field of `/api/credential`. |
| **EngiLoop account tokens** | They are encrypted with AES-256-GCM using a non-exportable Android Keystore key (`SecretStore`). If the key is lost, the user signs in again. |
| **Logs and diagnostics** | The engine password is replaced at the source. `Redactor` also masks known key formats (Anthropic, OpenAI, OpenRouter, Google, GitHub, GitLab, Slack, AWS, Hugging Face, Groq, JWTs), auth headers, `*_KEY`/`*_TOKEN`/`*_SECRET`/`*_PASSWORD` assignments and credentials inside URLs. This applies before lines are kept, and again on the diagnostics report before it is shared. |
| **Agent actions** | Safe mode is on by default. It adds rules after the agents' own rules in the engine config, so the engine asks before shell commands, before reading `.env` files and before touching anything outside the project. Prompts from sub-agent sessions are always shown. Undo is available for every turn. |
| **WebViews (editor, terminal)** | They load only bundled assets through `WebViewAssetLoader`. Every other request gets a 403, navigation is refused, and file and content access are off, so the JavaScript bridges can't be reached from web content. |
| **Runtime downloads** | Each download is checked against a SHA-256 hash in the bundled manifest before extraction. Extraction rejects path traversal. |
| **Git and terminal input** | git runs as an argv list, never a shell string. Branch names are validated so they can't be read as options. Clone URLs must be plain HTTPS with no embedded credentials. |
| **MCP servers and plugins** | The user adds them explicitly. Plugins carry a warning that they run with the engine's permissions. Remote MCP servers must use HTTPS. |
| **Subscriptions** | A plan is granted only after the backend verifies the purchase with Google. Each purchase token is bound to one account. Real-time notifications are re-checked with Google. |

## Known limits
- **Engine processes share one sandbox.** Everything inside the userland, including the agent's shell commands, MCP servers and plugins, runs as the app's Linux user. There is no further sandbox. A malicious plugin or MCP server can read the project and the engine's credentials. This is why safe mode is on by default and plugins are opt-in.
- **Plain-text MCP settings.** MCP headers and environment values are stored as plain JSON in the engine config inside the sandbox, because the engine reads them from there.
- **Rooted devices** can read the sandbox, as with any app.
- **Redaction is best effort.** It catches common formats, not every possible secret.

## Reporting
Please report security issues privately to the repository owner, not in public issues.
