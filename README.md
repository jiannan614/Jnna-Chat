English | [简体中文](README.zh-CN.md)

# Jnna

**A cloud-first, BYOK Android chat client, derived from [newo-ether/Agora](https://github.com/newo-ether/Agora).**

- `uk.jnna.chat` · 1.6.0 · Android 8.0+ (API 26) · target API 36
- Licensed **GNU GPL-3.0** ([LICENSE](LICENSE)) · modification notice in [NOTICE.md](NOTICE.md)

> This is an independent derivative of Agora. It is **not** an official Agora build and is not
> affiliated with or endorsed by the upstream project or its author. Upstream's name, logo and
> screenshots are not covered by the code licence. This app ships its own name, icon, application
> id and signing key, and installs alongside upstream.
>
> **Attribution in one line:** this fork is a substantial rework on top of the upstream proxy
> feature — an embedded tunnel engine and per-provider egress routing were added, and the rest of the
> upstream surface was removed or rewritten. See [NOTICE.md](NOTICE.md) for the itemised list.

---

## What this is

Upstream Agora is a BYOK *agent platform*: MCP, tool calling, scheduled automation, a semantic
index, an embedded WebUI, remote device control and a PRoot sandbox. This fork removes all of it
and keeps one thing:

> **A private, cloud-first chat client for users everywhere.** No cloud relay: every conversation
> goes through your own cloud API keys, sent directly to the provider you choose — whichever of the
> popular providers are available in your region — and model output is moderated by the cloud
> providers; conversations, attachments and keys stay on the device.

Key differences from upstream (full list in [NOTICE.md](NOTICE.md)):

| | Agora | Jnna |
|---|---|---|
| Scope | agent platform | chat client |
| Tool layer | tool calling, MCP, multi-round loop | none; requests declare no client tools |
| Cloud providers | 8 built in | one unified built-in list of 15 popular provider presets — DeepSeek, Qwen, Doubao, Hunyuan, GLM, Kimi, ERNIE, Spark, MiniMax, StepFun, GPT, Grok, Gemini, Claude, MiMo — plus Ollama; custom endpoints choose OpenAI-compatible, Google-native or Anthropic-native protocol |
| Provider adaptation | — | presets are adapted per provider and per model: thinking levels, search switches and length fields map onto each provider's official documented fields; Claude speaks native Anthropic Messages (prompt caching, hosted web search), Gemini speaks native generateContent (family-specific thinking, grounding search with citations), GPT / Grok use the Responses API for search (MiMo's search field is undocumented, so it stays off); other endpoints run in compatibility mode |
| On-device inference | — | none. No llama.cpp, JNI or GGUF; Ollama is reached only as an OpenAI-compatible endpoint, and model output is still moderated by the provider |
| Web search | pluggable search providers + fetch tools | server-side search routed by vendor protocol: DeepSeek flash hosted tool (with citations), GLM/Spark nested tools, Qwen/Hunyuan/ERNIE body switches, MiniMax/GPT/Grok Responses, Anthropic `web_search`, Gemini `googleSearch` grounding; compatibility-mode endpoints get no search |
| Network proxy | system-wide proxy assembly | app-scoped only: per-provider egress — direct, embedded tunnel (sing-box libbox) or your own local proxy, all driven by one source of truth — plus sing-box routing rules; no VPN permission, no device-wide traffic |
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
- Conversations grouped by today / yesterday / last 7 days / last month / earlier, with pinning and
  an **archive** section at the top of the sidebar.
- Long-term memory (optional, **local, off by default**): two layers — a conversation layer strictly
  isolated per chat, and a global layer with a 4-field user profile (identity / preferences / tech
  stack / ongoing projects) plus timestamped events shared across chats, gated by its own write
  switch (off by default). The model records/updates/deletes entries through an in-prose output
  protocol routed by a `type` field (legacy format still accepted); **requests declare no client
  tools**. Injection caps: 50 rows / 4000 characters per conversation, 20 rows / 2000 global
  characters (oldest dropped, pinned kept). Memory action cards under replies show the entry type
  (undo/restore, promote to global); Settings → Memory & data manages them per conversation. The
  Memory content page is a fixed-card puzzle layout (profile blocks + a "more memories" block,
  whole-row tap to edit) with a data group (export / import / clear global) and an injection
  preview. Standalone JSON export/import covers all layers (append or overwrite; append conflicts
  are resolved by the assistant asking you which version to keep).

**Group chat (BETA, experimental)**

- "New group chat" in the sidebar: several AI members share one conversation, each with its own
  persona (from system-prompt templates), model, temperature, output cap, thinking level and search
  switch; group settings are a dedicated two-screen flow (group → member editor) from the sidebar's
  group long-press menu. Groups have avatars and member ordering.
- Opt-in **group image generation**: per-member drawing toggle (off by default), a group-level image
  model and a per-turn image cap; a group without an image model never draws and never falls back
  to your 1:1 default. Only the first K enabled members (in order) are told they may draw each turn.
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

**Image and video generation**

- Two image paradigms: **standalone endpoints** (OpenAI, xAI) and **chat-inline models** (Gemini
  Nano Banana family, the provider saves the image itself). xAI receives `aspect_ratio` instead of
  the `size` it does not support; vendor content blocks surface as an explicit "image blocked" error.
- When a text model asks to draw, an **instant confirmation dialog** pops up (title, the model's
  prompt, model · size). Confirm to start the job; ignore — or tap outside / press Back — and
  nothing is sent and no quota is spent. Multiple requests queue one at a time.
- While a confirmed request is in flight the send button locks with a reason line; pending
  confirmations never lock it, and the card's cancel unlocks anytime. After success a persistent
  line shows "generated · model · size · elapsed" with real milliseconds.
- Generated images land in the message's image column: vision models automatically receive the
  latest one with your next message; image-to-text models transcribe and cache it.
- **Text-to-video** across OpenAI `/videos`, xAI and Google Veo as one async job model: submit →
  poll → automatic download. The local poll ceiling (30 min) is **not a failure** — the card keeps
  the vendor job id, and reopening the conversation checks it exactly once, never resubmitting.
  Clip length is a 1–60 s pass-through (quick picks are suggestions only). Every submission is
  confirmed first and charged against a separate daily quota (default 20, adjustable).
- The fullscreen viewer plays images **and videos** and has a one-tap download button: images save
  to `Pictures/Jnna`, videos to `Movies/Jnna`, with the real format/extension and an in-window
  success/failure toast.

**Network: proxy and tunnel**

Provider availability and network policies vary by region, workplace and campus. The optional
network layer lets the app keep working on restricted networks, while travelling, or behind a
corporate proxy — scoped to this app only.

- The local proxy settings (type / host / port / user / password / bypass) **actually apply** to
  this app's own requests. Loopback and private ranges are always bypassed — a local Ollama is
  never pushed through a proxy.
- Import tunnel share links in bulk: **VLESS / Shadowsocks (SIP002 and legacy) / Trojan**, with
  REALITY, uTLS fingerprints, ALPN, WS host, gRPC service name and SS plugin parameters. Fields
  that cannot be parsed are flagged, never silently dropped; the raw URI stays copyable.
- **Embedded tunnel engine** (sing-box libbox, built from source at a locked tag): enable a node
  with one tap and this app's requests go through it. The engine only listens on a loopback SOCKS
  port — **no VpnService / TUN, no VPN permission, no device-wide traffic**.
- **Per-provider egress, three ways**: each provider is set to **direct**, **tunnel** or **local
  proxy** on the network page, and that one choice is the only thing every layer reads. (Through
  1.5 the tunnel quietly occupied the app's single proxy slot, so a provider marked "direct" still
  left through it; 1.6.0 gives the three egresses one owner.)
- **Explicit is explicit**: a provider you pointed at the tunnel or at the local proxy never falls
  back on its own. When that route cannot be used the request stops with a sentence naming the
  provider and the way out — "set to tunnel, but no tunnel is running: enable a node, or set this
  provider back to direct". Nothing is silently re-routed to look healthy.
- **Providers you left unset are always direct**: 1.6.0 removed the "follow the default exit" layer.
  Turning the tunnel or the local proxy on or off no longer changes where any provider goes — only
  that provider's own three-way choice does. Endpoints on this device or your LAN are always direct.
- **Advanced: sing-box routing rules** for domain suffix / keyword / IP range / port matchers with
  proxy / direct / block actions; add, delete, reorder, toggle. Built-in direct rules for major
  provider endpoints can be disabled but not deleted; private ranges and loopback are always direct.
- **Engine failure is fail-safe, not fail-silent**: the engine stops and the proxy slot goes back to
  your manual setting, so nothing is left half-routed. Cold start never reconnects silently — the
  last node is offered as an explicit "restore" action. No background keep-alive: the tunnel lives
  and dies with the app process.
- **Diagnostics**: every request records which egress it actually took, with the provider name, in a
  copyable log — the direct answer to "so which way did it leave?".
- Engine is **arm64-v8a only**; on 32-bit devices it reports "unsupported" and stays direct.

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
  The message list shrinks with the keyboard so earlier messages stay visible. The drawer and the
  sidebar are mutually exclusive: opening one closes the other.

**Model access**

- **DeepSeek** (built in): server-side `deepseek_web_search` with citation sources.
- **One built-in provider list**: 15 popular providers — DeepSeek, Qwen, Doubao, Hunyuan, GLM,
  Kimi, ERNIE, Spark, MiniMax, StepFun, GPT, Grok, Gemini, Claude, MiMo — and Ollama, each with its
  own icon; aggregators such as SiliconFlow are added as custom endpoints.
- **Per-provider dialect adaptation**: across the preset list, thinking switches, effort enums,
  search fields and length fields follow each provider's official documentation, per model — a
  single dialect table is the source of truth (the table covers the 10 OpenAI-compatible
  providers with documented dialects; Claude and Gemini use native protocols instead, and
  GPT / Grok / MiMo pin their own dialect entries). Doubao's `auto` third state is wired on the request
  side (UI switch pending).
- **Native protocols where they differ**: Claude uses the Anthropic Messages API (prompt caching 5 m / 1 h,
  hosted `web_search`); Gemini uses Google generateContent (thinking budget vs level by model
  family, `googleSearch` grounding with citation sources and the vendor's search queries shown).
  GPT / Grok use the Responses API for search; MiMo's search field shape is undocumented, so its
  search switch is hidden (fail-closed).
- **Custom providers**: choose the protocol (OpenAI-compatible / Google-native / Anthropic-native).
  On the OpenAI-compatible path, dialect is inferred **only from the endpoint's domain** (official
  vendor domains get their dialect; everything else runs in compatibility mode) and can also be
  picked manually from the full list — the stored pick is never migrated, and the resolved dialect
  is shown next to it. Compatibility mode sends the standard OpenAI body only and **offers no web
  search** — renamed relay models are never mistaken for a vendor's own.
- **Ollama (compatibility mode)** at `http://127.0.0.1:11434/v1`, no API key, model list from `/models`.
- Thinking levels are clamped to each model's documented enum (e.g. DeepSeek low/high/max, GLM 5.2
  seven levels vs 5.3 three, MiniMax none) and mapped to the fields the vendor accepts; sampling
  parameters are stripped in thinking mode where the vendor requires it.
- Media models are classified chat / image / video: the conversation picker and manual compaction
  list chat models only; the "+" drawer has a dedicated "Generate video" entry.

**Data**

- Attachments: image / file / camera; images are readable by vision models.
- `.jnna` archive import-export (settings, **all memory layers** and optional keys; still reads old
  `.agora` archives), compatible with the upstream format. Memory import offers append (default;
  conflicting versions coexist until the assistant asks you which to keep) or overwrite (replace by
  entry identity, never wipe the rest).
- Import conversations from third-party chat app exports (ChatGPT, Claude `.zip`).
- Automatic backup (optional interval and retention count).
- API keys use AES-256-GCM envelope encryption via the Android Keystore (plaintext fallback
  only if the keystore is unavailable — see [PRIVACY.md](PRIVACY.md)).
- System prompts, automatic title generation, voice transcription (OpenAI-compatible
  `/audio/transcriptions` endpoint).

**Appearance**

- Six glass materials in one spec table: **liquid, acrylic, frosted, clear, paper and black carbon
  fiber**, applied globally to every glass pane (off by default). The former "brushed metal" is now
  black carbon fiber (near-black base + 2×2 twill); the stored value is unchanged, so old backups
  keep their material. Material picking is a single dropdown row in Settings.
- 12 colour schemes (including Amber, Mint, Copper and Plum), all keeping text/background contrast
  ≥ 4.5:1 in both light and dark themes.
- Optional animated colour backdrop: the primary glow drifts slowly beneath settings and chat,
  linked to the colour scheme (off by default).
- Custom chat wallpaper (gallery pick + adjustable dimming); the pick entry recommends a portrait
  phone-ratio photo to avoid cropped or misaligned backgrounds.
- Three message bubble styles: **bubble / plain / user-only** (AI replies sit directly on the
  background). The AI action bar reads copy / share / more, with branch, regenerate and elapsed
  time inside "more". Custom font, dark / light / follow-system.
- Settings pages have a fixed compact title with no black backing bar; the Back key always returns
  to the parent screen (group settings and memory subpages included).
- Thinking-level particle slider: snow particles accelerate with the level, frame-clock driven,
  redraw without recomposition.
- 120 Hz: requests the display's highest refresh rate at its native resolution on startup.
- 12 UI languages, including Simplified and Traditional Chinese.

---

## Build

JDK 17+ and Android SDK 36. No submodules; the app itself needs no NDK/CMake. The single native
dependency is the optional tunnel engine, shipped as a prebuilt AAR (`app/libs/libbox.aar`,
arm64-v8a only) so a normal Gradle build needs no Go toolchain or network. It is built from sing-box
source at a locked tag; the build script (`scripts/build-libbox.ps1`), build parameters and
checksums are committed — see [NOTICE.md](NOTICE.md). There is still no on-device inference.

```bash
git clone https://github.com/jiannan614/Jnna-Chat.git
cd Jnna-Chat
export JAVA_HOME=/path/to/jdk17        # Android Studio's bundled JBR works too
./gradlew :app:assembleFdroidRelease
```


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
├── api/           provider adapters (openai/ anthropic/ google/ video/), HTTP, stream parsing
├── data/          Room database, settings, import-export, backup, default prompts, vendor presets, tunnel stores
├── di/            manual container, proxy-settings synchronizer
├── tunnel/        embedded tunnel engine: libbox bridge, lifecycle controller
├── model/         model-level capability tables (thinking, media kind, image paradigm)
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
  search protocols and is not supported in-app yet. **Compatibility-mode endpoints (non-official
  domains) get no web search at all.**
- No client-side tool calling. Tool syntax written into prose is stripped in both the display layer
  and the request replay path (see `api/ServerToolMarkup.kt`).
- **Plaintext HTTP is allowed only on loopback**: `localhost` / `127.0.0.1` / `10.0.2.2` (for Ollama
  and local development). A LAN `http://192.168.x.x` custom endpoint is rejected by the system — use
  `https`, or map it to a local port via `adb reverse`.
- No on-device inference: all model output is processed and moderated by the cloud provider; the
  app cannot chat offline.
- Database version 47 (memory, group and archive tables are our own incremental migrations; schemas
  exported per version under `app/schemas/`). Upstream `tasks` / `loops` / `embeddings` table
  structures are kept for the migration chain but no longer written.
- Group chat is BETA and experimental: not guaranteed complete, not a headline feature.
- MiniMax offers no effort levels (the field is undocumented on its OpenAI-compatible API); Doubao's
  `auto` thinking state has no UI switch yet.
- **Some presets and generation paths are integrated, not field-verified**: the GPT / Grok /
  Gemini / Claude / MiMo presets, image generation and video generation were implemented against
  official documentation
  snapshots; no real API key has exercised them end-to-end yet. Expect wording like "supported",
  not "stable". In-app, those preset rows carry a "doc-only · not field-tested" badge; the project
  site uses the same wording.
- **Tunnel engine**: arm64-v8a only (32-bit devices stay direct); no background keep-alive (the
  tunnel dies with the process); no per-connection "which rule matched" visibility (the shipped
  libbox exposes a command/log interface, not a per-connection rule tag); routing rules have no
  JSON import/export yet. The engine starts and stops on a real device (Android 17) as of 1.6.0;
  still unverified are the four per-provider egress checks (non-quick port persisting, auto-start
  after a process kill, same egress three times in a row, an unreachable provider failing on direct
  and succeeding through the tunnel) and image fetches that bypass routing — see CHANGELOG 1.6.0.
- Video: no image-to-video, and no per-vendor billing display for video usage.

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
- The optional tunnel engine is **sing-box / libbox** (Copyright SagerNet, **GPL-3.0**), built from
  source at tag v1.14.9; build script, parameters and checksums are in [NOTICE.md](NOTICE.md).

If you redistribute this app or a modified version, keep these notices, state your changes, and
provide the complete source under GPL-3.0.

```
Copyright (C) 2026 Jn
SPDX-License-Identifier: GPL-3.0-only
```