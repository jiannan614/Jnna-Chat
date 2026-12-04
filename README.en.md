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

| | Agora | Jnna |
|---|---|---|
| Scope | agent platform | chat client |
| Tool layer | tool calling, MCP, multi-round loop | none; requests declare no client tools |
| Cloud providers | 8 built in | One built-in list: DeepSeek + 3 curated Chinese presets (Qwen, Doubao, Hunyuan) + Ollama; every other vendor is added as an OpenAI-compatible endpoint |
| Chinese vendors | — | 3 curated presets with automatic thinking-dialect mapping; the rest run in compatibility mode |
| On-device inference | — | none. No llama.cpp, JNI or GGUF; as of 0.6.0 Ollama is reached only as an OpenAI-compatible endpoint in compatibility mode |
| Web search | pluggable search providers + fetch tools | server-side search routed by vendor protocol: DeepSeek flash hosted tool (with citations), GLM/Spark nested tools, Qwen/Hunyuan/ERNIE body switches, MiniMax Responses |
| Automation / sandbox / WebUI / remote | yes | removed |
| Memory / semantic index | agent memory + RAG | upstream systems removed; a lightweight long-term memory of our own (local, off by default — see Features), no semantic index |
| Application id | `com.newoether.agora` | `uk.jnna.chat` |

No client-side tool schema is ever advertised (provider-hosted search tools aside); tool-call syntax
written into prose is stripped in both the display layer and the request replay path (see
`api/ServerToolMarkup.kt`).

## Features

- Tree-structured conversations: edit, regenerate, branch and switch branches.
- Composer row reads model, thinking, web search, context ring, plus, send; the context ring opens a
  drawer with exact token counts. In group mode model, thinking and web search are hidden — each
  member uses its own settings. "+" opens a full-width frosted drawer: page one holds the context
  board and camera/photo/video/file tiles; page two holds compact, advanced, service tier, code
  execution, Shell and low-context mode. Opening it dismisses the keyboard; tap outside, press Back,
  tap the handle or refocus the input to close. The message list shrinks with the keyboard so earlier
  messages stay visible.
- Streaming Markdown + LaTeX, highlighted code blocks, copy.
- Compact: long conversations collapse into a summary capsule instead of evicting the window.
- Server-side web search routed by vendor protocol (DeepSeek flash hosted tool with citations,
  GLM/Spark nested tools, Qwen/Hunyuan/ERNIE body switches, MiniMax Responses); thinking effort levels
  trimmed to what the model supports.
- Built-in provider list, each with its own icon: DeepSeek, Qwen, Doubao, Hunyuan, Ollama. GLM, Kimi, MiniMax, ERNIE, Spark, StepFun and SiliconFlow are added as custom endpoints.
- Three curated domestic presets whose thinking levels and search switches map onto the fields each vendor documents.
- Custom providers in **compatibility mode**: name, base URL and API key (a URL alone reads as not configured), standard OpenAI body only (`reasoning_effort`, `web_search_options`). No vendor-private field is guessed, so thinking and search are best-effort; switch them off if the endpoint rejects the request.
- Ollama in compatibility mode at `http://127.0.0.1:11434/v1`, no API key, model list from `/models`.
- Long-term memory (optional, **local, off by default**): two layers — a conversation layer strictly
  isolated per chat, and a global layer with a 4-field user profile plus timestamped events shared
  across chats, gated by its own write switch (off by default). The model records/updates/deletes
  entries through an in-prose output protocol; **requests declare no client tools**. Injection caps:
  50 rows / 4000 characters per conversation, 20 rows / 2000 global characters (oldest dropped,
  pinned kept). Memory action cards under replies (layer badge, undo/restore, promote to global);
  Settings → Memory & data manages them per conversation. The Memory content page merges profile and
  global entries into one editable name-content list with standalone JSON export/import covering all
  layers (append or overwrite; append conflicts are resolved by the assistant asking you which to keep).
- Group chat (**BETA, experimental**): several AI members share one conversation, each with its own
  persona (from system-prompt templates), model, temperature, output cap, thinking level and search
  switch; group settings live in the sidebar's group long-press menu. Routing: `@name` (full-width ＠
  included) or leading names first, uncapped; otherwise the listen mode falls back to everyone or
  programmatic matching (member names / trigger words, up to 5). Routed members speak **serially**,
  each seeing the earlier replies; one failure does not break the chain and Stop halts the rest.
  History enters each member's request as a speaker-tagged transcript with a situation card stating
  identity and trigger; shared fact cards and group memories are attributed to their recorder, so no
  member mistakes another's words for its own identity or memories. Memory is shared group-wide and
  tagged "recorded by ××"; anaphoric follow-ups inherit entities from the previous member's reply.
  BETA: rough edges expected, behaviour may change.
- Attachments (image / file / camera), `.jnna` archive import-export (settings, **all memory layers**
  and optional keys; append or overwrite for memory; still reads old `.agora` archives), third-party
  chat app (.zip) import, automatic backup under `Download/JnnaChat/Backup`.
- AES-256-GCM envelope encryption for API keys via the Android Keystore.
- Acrylic glass surfaces, an optional animated colour backdrop, optional liquid glass (a static
  46–78% tint over a magnified backdrop slice with a specular rim, applied to every pane), message
  bubbles, custom font, 120 Hz. Dialogs, bottom sheets, menus and Settings cards use a frosted fill;
  page backgrounds stay transparent.
- Custom chat wallpaper (gallery pick + adjustable dimming); the pick entry shows a recommended portrait screen-ratio hint to avoid cropped or misaligned backgrounds.
- 12 UI languages, including Simplified and Traditional Chinese.

## Build

JDK 17+ and Android SDK 36 only. No submodules, no NDK/CMake — the project contains no native code
since 0.5.0.

```bash
git clone https://github.com/jiannan614/Jnna-Chat.git
cd Jnna-Chat
export JAVA_HOME=/path/to/jdk17
./gradlew :app:assembleFdroidRelease
```

Gitee mirror (latest code lands there first): <https://gitee.com/jiannan614/Jnna-Chat>

Output: `app/release/jnna.apk` (the `copyFdroidApk` task renames the artifact; the version lives inside
the APK, not in the file name). Without a keystore in `local.properties` the release falls back to
**debug signing and logs a warning** — that build is fine for local testing but must not be published,
because the debug key differs per machine and existing installs cannot be upgraded over it.

This repository carries source only; APKs are published on the project site and in Releases with a
SHA-256 next to each download.

Handwritten Kotlin is capped at 800 lines per file and enforced by `verifyKotlinFileSize`.

## Documentation

- [ARCHITECTURE.md](ARCHITECTURE.md) — current system structure.
- [CHANGELOG.md](CHANGELOG.md) — release history.
- [PRIVACY.md](PRIVACY.md) — what leaves the device.

## Licence

GNU GPL-3.0. Upstream Agora is copyright its respective authors and was relicensed to GPL-3.0 from
v2.2.0 onward; this fork stays on the same licence. The upstream copyright and licence text are kept
intact; the modifications made here are enumerated in [NOTICE.md](NOTICE.md) per GPL-3.0 §5(a). This
repository is the complete corresponding source.

Gradle dependencies keep their own Apache-2.0 / MIT terms, listed in-app under About → open-source
licences.

```
Copyright (C) 2026 Jn
SPDX-License-Identifier: GPL-3.0-only
```

