English | [简体中文](README.zh-CN.md)

# Jnna

**A cloud-only, BYOK Android chat client, derived from [newo-ether/Agora](https://github.com/newo-ether/Agora).**

- `uk.jnna.chat` · 1.2.0-BETA · Android 8.0+ (API 26) · target API 36
- Licensed **GNU GPL-3.0** ([LICENSE](LICENSE)) · modification notice in [NOTICE.md](NOTICE.md)

> This is an independent derivative of Agora. It is **not** an official Agora build and is not
> affiliated with or endorsed by the upstream project or its author. Upstream's name, logo and
> screenshots are not covered by the code licence. This app ships its own name, icon, application
> id and signing key, and installs alongside upstream.

---

## What this is

Upstream Agora is a BYOK *agent platform*: MCP, tool calling, scheduled automation, a semantic
index, an embedded WebUI, remote device control and a PRoot sandbox. This fork removes all of it
and keeps one thing:

> **A private, cloud-first chat client.** No cloud relay: every conversation goes through your own
> cloud API keys, sent directly to the vendor you choose, and model output is moderated by the cloud
> providers; conversations, attachments and keys stay on the device.

Key differences from upstream (full list in [NOTICE.md](NOTICE.md)):

| | Agora | Jnna |
|---|---|---|
| Scope | agent platform | chat client |
| Tool layer | tool calling, MCP, multi-round loop | none; requests declare no client tools |
| Cloud providers | 8 built in | one built-in list: DeepSeek + 3 curated Chinese presets (Qwen, Doubao, Hunyuan) + Ollama; every other vendor is added as an OpenAI-compatible endpoint |
| Chinese vendors | — | 3 curated presets with deep adaptation: thinking levels and search switches map onto each vendor's private fields; the rest run in compatibility mode |
| On-device inference | — | none. No llama.cpp, JNI or GGUF; as of 0.6.0 Ollama is reached only as an OpenAI-compatible endpoint, and model output is still moderated by the provider |
| Web search | pluggable search providers + fetch tools | server-side search routed by vendor protocol: DeepSeek flash hosted tool (with citations), GLM/Spark nested tools, Qwen/Hunyuan/ERNIE body switches, MiniMax Responses |
| Automation / sandbox / WebUI / remote | yes | removed |
| Memory / semantic index | agent memory + RAG | upstream systems removed; a lightweight long-term memory of our own (local, off by default — see Features), no semantic index |
| Application id | `com.newoether.agora` | `uk.jnna.chat` |

No client-side tool schema is ever advertised (provider-hosted search tools aside); tool-call syntax
written into prose is stripped in both the display layer and the request replay path (see
`api/ServerToolMarkup.kt`).

---

## Features

**Conversations**

- Tree-structured messages: edit, regenerate, branch and switch branches — any node can grow a new
  conversation path.
- Streaming Markdown + LaTeX, highlighted code blocks with copy.
- Compact: long conversations collapse into a summary capsule instead of evicting the window.
- Message actions: copy, regenerate, branch, share; an "AI-generated, verify carefully" notice
  accompanies every fourth model reply.
- Conversations grouped by today / yesterday / last 7 days / last month / earlier, with pinning.
- Long-term memory (optional, **local, off by default**): two layers — a conversation layer strictly
  isolated per chat, and a global layer with a 4-field user profile (identity / preferences / tech
  stack / ongoing projects) plus timestamped events shared across chats, gated by its own write
  switch (off by default). The model records/updates/deletes entries through an in-prose output
  protocol; **requests declare no client tools**. Injection caps: 50 rows / 4000 characters per
  conversation, 20 rows / 2000 global characters (oldest dropped, pinned kept). Memory action cards
  under replies (layer badge, undo/restore, promote to global); Settings → Memory & data manages
  them per conversation. The Memory content page merges profile and global entries into one
  editable name-content list with standalone JSON export/import covering all layers (append or
  overwrite; append conflicts are resolved by the assistant asking you which version to keep).

**Group chat (BETA, experimental)**

- "New group chat" in the sidebar: several AI members share one conversation, each with its own
  persona (from system-prompt templates), model, temperature, output cap, thinking level and search
  switch; group settings live in the sidebar's group long-press menu.
- Routing: `@name` (full-width ＠ included) or leading names first, uncapped; otherwise the listen
  mode falls back to everyone, or programmatic matching (member names / trigger words, up to 5).
- Routed members speak **serially**, each seeing the earlier replies; one member's failure does not
  break the chain, and Stop halts the rest.
- Context decontamination: history enters each member's request as a speaker-tagged transcript with
  a situation card stating identity and trigger; shared fact cards and group memories are attributed
  to their recorder, so no member mistakes another's words for its own identity or memories.
- Memory is shared group-wide and tagged "recorded by ××"; anaphoric follow-ups ("it", "this one")
  inherit entities from the previous member's reply.
- BETA: rough edges expected, interaction and behaviour may change.

**Composer and the "+" drawer**

- The bottom control row reads model, thinking, web search, context ring, then "+" and send;
  thinking, search and the ring sit next to the model, and search is only available when the model
  supports it. The ring shows context usage and opens a drawer with exact token counts. In group
  mode model, thinking and search are hidden — each member uses its own settings.
- "+" opens a full-width frosted drawer: page one holds the context board and camera / photo /
  video / file tiles; page two holds compact, advanced, and — where available — service tier, code
  execution, Shell and low-context mode. Swipe or tap the page dots to switch.
- Opening the drawer dismisses the keyboard and clears focus; its height is fixed. Close it by
  tapping "+" again, tapping outside, pressing Back, tapping the handle or refocusing the input.
  The message list shrinks with the keyboard so earlier messages stay visible.

**Model access**

- **DeepSeek** (built in): server-side `deepseek_web_search` with citation sources.
- **One built-in provider list**: DeepSeek, Qwen, Doubao, Hunyuan, Ollama, each with its own icon;
  other vendors (GLM, Kimi, MiniMax, ERNIE, Spark, StepFun, SiliconFlow, …) are added as custom
  endpoints.
- **3 curated Chinese presets** (deep adaptation): Qwen, Doubao and Hunyuan thinking levels and
  search switches map onto vendor-private fields (in-chat search: DeepSeek / Hunyuan / Qwen;
  Doubao search requires the Responses API and is not offered in-app yet).
- **Custom providers (compatibility mode)**: name, base URL and API key connect any OpenAI-compatible
  endpoint (a URL alone reads as not configured). Standard OpenAI body only (`reasoning_effort`,
  `web_search_options`); no vendor-private field is guessed, so thinking and search are best-effort —
  switch them off if the endpoint rejects the request.
- **Ollama (compatibility mode)** at `http://127.0.0.1:11434/v1`, no API key, model list from `/models`.
- Thinking levels (off / low / medium / high / extra-high) are clamped to each model's supported
  enum and mapped to the fields the vendor accepts (`thinking.type`, `enable_thinking`,
  `reasoning_effort`, `output_config.effort`, …).

**Data**

- Attachments: image / file / camera; images are readable by vision models.
- `.jnna` archive import-export (settings, **all memory layers** and optional keys; still reads old
  `.agora` archives), compatible with the upstream format. Memory import offers append (default;
  conflicting versions coexist until the assistant asks you which to keep) or overwrite (replace by
  entry identity, never wipe the rest).
- Import conversations from third-party chat app exports (ChatGPT, Claude `.zip`).
- Automatic backup (optional interval and retention count).
- API keys use AES-256-GCM envelope encryption via the Android Keystore.
- System prompts, automatic title generation, voice transcription (OpenAI-compatible
  `/audio/transcriptions` endpoint).

**Appearance**

- Acrylic glass surfaces: composer, sidebar, settings and message bubbles share one `glassSurface`.
- Optional animated colour backdrop: the primary glow drifts slowly beneath settings and chat,
  linked to the colour scheme (off by default).
- Optional liquid glass: a static 46–78% tint over a refracted wallpaper slice with a specular rim,
  applied to every glass pane (off by default, requires acrylic glass). Dialogs, bottom sheets,
  menus and settings cards use a frosted fill; page backgrounds stay transparent.
- Custom chat wallpaper (gallery pick + adjustable dimming); the pick entry recommends a portrait
  phone-ratio photo to avoid cropped or misaligned backgrounds.
- Optional message bubbles, custom font, dark / light / follow-system.
- Thinking-level particle slider: snow particles accelerate with the level, frame-clock driven,
  redraw without recomposition.
- 120 Hz: requests the display's highest refresh rate at its native resolution on startup.
- 12 UI languages, including Simplified and Traditional Chinese.

---

## Build

JDK 17+ and Android SDK 36 only. No submodules, no NDK/CMake — the project contains no native code
since 0.5.0.

```bash
git clone https://github.com/jiannan614/Jnna-Chat.git
cd Jnna-Chat
export JAVA_HOME=/path/to/jdk17        # Android Studio's bundled JBR works too
./gradlew :app:assembleFdroidRelease
```

Gitee mirror (latest code lands there first): <https://gitee.com/jiannan614/Jnna-Chat>

Output: `app/release/jnna.apk` — the `copyFdroidApk` task copies the APK from
`app/build/outputs/apk/fdroid/release/` and renames it; the version lives inside the APK, not in the
file name.

Signing: with `storeFile` / `storePassword` / `keyAlias` / `keyPassword` in `local.properties` the
release uses that keystore; otherwise it **falls back to debug signing and logs a warning**. A
debug-signed build is fine for local testing but must not be published — the debug key differs per
machine and existing installs cannot be upgraded over it. CI uses the repository secrets
`KEYSTORE_BASE64` / `KEYSTORE_PASSWORD` / `KEY_ALIAS` / `KEY_PASSWORD`.

This repository carries source only; APKs are published on the project site and in Releases with a
SHA-256 next to each download.

**Windows build note**

- If the Gradle daemon occasionally hangs, kill `java.exe` and rerun; no NDK environment is needed.

Handwritten Kotlin is capped at 800 lines per file, enforced at build time by `verifyKotlinFileSize`;
oversized files must be split by responsibility, not compressed into fewer lines.

---

## Project structure

```
app/src/main/java/uk/jnna/chat/
├── api/           provider adapters (openai/), HTTP, stream parsing
├── data/          Room database, settings, import-export, backup, default prompts, CN presets
├── viewmodel/     conversation runtime: command mailbox, generation pipeline, context, compact, branches
├── ui/            chat/ (list, composer, sidebar), settings/, onboarding/, theme/, common/
├── diagnostics/   local diagnostic event buffer (developer mode)
└── service/       foreground generation service, auto-backup worker
```

See [ARCHITECTURE.md](ARCHITECTURE.md) for the full structure and [CHANGELOG.md](CHANGELOG.md) for
release history.

---

## Known limitations

- **Web search**: DeepSeek only on flash-series models; Hunyuan (TokenHub requires enabling the
  search plugin in its console first) and Qwen use their private switches. MiniMax switches to the
  official Responses API when search is on (`tools:[{"type":"web_search"}]`) and back to Chat
  Completions when off. Doubao / Kimi / StepFun search goes through the Responses API or separate
  search protocols and is not supported in-app yet.
- No client-side tool calling. Tool syntax written into prose is stripped in both the display layer
  and the request replay path (see `api/ServerToolMarkup.kt`).
- **Plaintext HTTP is allowed only on loopback**: `localhost` / `127.0.0.1` / `10.0.2.2` (for Ollama
  and local development). A LAN `http://192.168.x.x` custom endpoint is rejected by the system — use
  `https`, or map it to a local port via `adb reverse`.
- No on-device inference: all model output is processed and moderated by the cloud provider; the
  app cannot chat offline.
- Database version 45 (memory and group tables are our own incremental migrations; schemas exported
  per version under `app/schemas/`). Upstream `tasks` / `loops` / `embeddings` table structures are
  kept for the migration chain but no longer written.
- Group chat is BETA and experimental: not guaranteed complete, not a headline feature.

---

## Licence and acknowledgements

Released under the **GNU General Public License v3.0**, full text in [LICENSE](LICENSE).

- Upstream: **Agora** by newo-ether, <https://github.com/newo-ether/Agora>. Upstream relicensed to
  GPL-3.0 from v2.2.0 onward; this fork stays on the same licence.
- Modifications, deletions and behaviour changes are enumerated per GPL-3.0 §5(a) in
  [NOTICE.md](NOTICE.md).
- The upstream copyright and licence text are kept intact; this repository is the complete
  corresponding source.
- AndroidX, Compose, Room, OkHttp and other dependencies keep their own Apache-2.0 / MIT terms,
  listed in-app under About → open-source licences.

If you redistribute this app or a modified version, keep these notices, state your changes, and
provide the complete source under GPL-3.0.

```
Copyright (C) 2026 Jn
SPDX-License-Identifier: GPL-3.0-only
```