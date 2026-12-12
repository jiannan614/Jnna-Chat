# Provider Output and Controls Contract

> Fork note (2026-11-17): the built-in cloud providers that exposed OpenAI Search and Service Tier
> were removed. The thinking-effort mapping is live and shared with the domestic presets; the
> Responses/Service Tier controls survive only as inert plumbing for custom OpenAI-compatible
> endpoints that actually implement them. Treat the availability rules below as a description of
> that plumbing, not as a claim that this app offers OpenAI-hosted search.
>
> Fork note (2026-11-18, 0.6.0): the **Responses API toggle is gone from the provider detail page**.
> This build is a conversation client, not a general agent shell, so the Responses transport is no
> longer reachable from the UI: `responsesApiEnabled` stays `false` for every provider a user can
> configure, and imported records keep decoding so historical exports do not break. The
> availability sentences below therefore describe stored data, not something the settings UI can
> turn on. A hand-added endpoint gets a plain OpenAI Chat Completions body instead — see
> `VendorRequestAdapter.applyCompatibilityMode`.

This is a binding part of the [message generation contract](message-generation.md).
It preserves the requirements of section 8.9; scope and authority are unchanged.

An official OpenAI Provider or a custom Provider selected as OpenAI-compatible, together with
Responses API enabled, is sufficient to expose both `OpenAI Search` and `Service Tier` in the
conversation UI. No model-name allowlist, capability-discovery request, or extra relay declaration
may suppress those controls. In local chat, the tier choices shown inside the available control
follow the built-in official model support table; an unlisted official model or a custom relay's
model offers all five choices for server-side validation. This is a positive control-availability
rule; it does not redefine any separately supported Service Tier surface outside Responses.

The immutable generation snapshot freezes both choices. When OpenAI Search is enabled, the existing
OpenAI-compatible Responses request includes the native `web_search` tool. When Service Tier is
enabled, that same request includes the selected model's mapped `service_tier` value. The five
normalized values are `auto`, `default`, `flex`, `fast`, and `ultrafast`. Historical `scale` is
normalized to `default`; historical `priority` is normalized to `fast` on read, save, import and
request capture. Changing models never rewrites the stored choice. `auto` and `default` stay as
selected; unsupported `flex` maps to `default`; unsupported `fast` or `ultrafast` maps to a
supported accelerated tier if present, otherwise `default`. Only documented official models have
restricted choices. Offering `ultrafast` for a model does not establish account access: the UI
warns that permission may be required. Chat Completions omits this Responses-only field. The
ordinary Provider owns request serialization; UI visibility must not create a second request path.

Every OpenAI-compatible Chat request forwards a captured non-null `temperature`, `max_tokens`,
`top_p`, `frequency_penalty`, and `presence_penalty` without model-family remapping. Thinking is a
separate protocol-local control. Alibaba Qwen hybrid families serialize top-level
`enable_thinking`, and serialize `thinking_budget` only while thinking plus the budget control are
enabled. Qwen 3.8 Max/Flash serialize their documented `reasoning_effort` values, or
`thinking_budget`, never both. Documented Qwen thinking-only models reject a disabled-thinking
request locally before HTTP. Groq maps only its documented Qwen 3.6, Qwen 3.8, and GPT-OSS model IDs
to their respective effort value sets; GPT-OSS rejects off/`none` locally. Custom OpenAI Chat
relays map raw Qwen 3.8 model names to `none`/`low`/`medium`/`xhigh`; unrelated model names remain
untouched. OpenAI Responses forwards temperature, max output tokens, and top-p but has no native
frequency/presence fields in this request contract, so those penalties are protocol N/A rather than
silently approximated.

Anthropic keeps temperature/top-p only on its legacy request families and has no native
frequency/presence penalty fields. With legacy manual thinking enabled, temperature is omitted and
top-p is forwarded only in the protocol-compatible 0.95–1 range; with thinking off, both captured
values are forwarded. Manual-thinking families use `thinking.type=enabled` plus the captured budget;
adaptive families use `thinking.type=adaptive` plus `output_config.effort`.
Sonnet 5 and Opus 5 serialize `thinking.type=disabled` when thinking is off, without `display` or
`budget_tokens`, and retain their effort control. Fable 5, Mythos 5, and Mythos Preview reject off
locally before HTTP. Opus 5 does the same when off is combined with `xhigh` or `max`; high and lower
efforts remain valid. Legacy non-thinking/default-off families continue omitting `thinking` rather
than receiving a current-only disabled shape.

Embedded Local requests and Ollama transports were removed in 0.5.0. Only OpenAI-compatible cloud
providers remain; they forward temperature, top-p, max tokens, frequency penalty, and presence
penalty in the Chat Completions body.

### Platform difference: DeepSeek models hosted by DashScope (2026-11-28)

The `VendorFlavor` is a property of the endpoint, not of the model name. `dashscope.aliyuncs.com`
resolves to `QWEN` even when the model id says `deepseek-…`, and the interactive composer, the
request builder and the discovery gate all read that one resolution. A DeepSeek model served by
Bailian therefore speaks the Qwen body dialect:

| Concern | `api.deepseek.com` (official) | DashScope-hosted DeepSeek |
|---|---|---|
| Thinking switch | `thinking: {type: enabled/disabled}` | `enable_thinking: true/false` |
| Effort enum | `low` / `high` / `max` | `reasoning_effort` clamped to the Qwen list `low` / `medium` / `xhigh` |
| Web search | hosted tool `tools: [{"type":"deepseek_web_search"}]`, flash family only | `enable_search: true` + `search_options`, same switch as Qwen |
| Sources | `delta.annotations[].url_citation` with offsets | tolerant `search_info` / `search_results` reader, no offsets |

The effort mismatch is a **known, unverified deviation**: the Qwen capability table is applied to
these models because the platform is DashScope, and whether the service clamps `xhigh` for a
`deepseek-*` model has not been confirmed on a device. It is not treated as verified. If a
`reasoning_effort` of `xhigh` is rejected with HTTP 400, the fix is a second capability table keyed
by platform × model family — not a per-model `modelId.contains(...)` branch.

The Qwen-side web-search model list is a positive table
(`api/VendorRequestAdapter.isDashScopeDeepSeekModel`): the v4 pro/flash families — including point
releases such as `deepseek-v4.1-flash` — and the v3.2 line. Everything else, notably the
`deepseek-r1-distill-*` line and any id Bailian has not documented as search-capable, fails closed:
the switch stays visible but disabled. Adding a newly released search-capable model is a one-line
change to that table.

Two response-side details are platform behaviour rather than policy. Cached input tokens arrive only
as `prompt_tokens_details.cached_tokens` (Bailian never sends DeepSeek's top-level
`prompt_cache_hit_tokens`), and a source that is reported without offsets is rendered in the sources
strip with no inline anchor — the client never invents an offset. When a request really carried the
search switch, the reply has text, and no source came back at all, `GenerationManager` writes one
`AgoraWebSearch` `DebugLog` line and changes nothing on screen: the vendor can accept
`enable_search` with HTTP 200 and answer from memory, and that silent no-op is the case worth being
able to diagnose.

**Not supported: search sources on Bailian (decision, 2026-11-28).** Model Studio documents that the
OpenAI-compatible endpoint does not return search sources at all, and that the Responses endpoint
returns them without inline `[n]` markers. Bailian searches therefore produce no source strip in this
build. Switching a search-enabled request onto DashScope's native protocol would supply both, but
that moves request building, streaming and the answer text of a working vendor path into a second
transport; the owner rejected it after review (relay compatibility and blast radius on the transport
layer). Do not reintroduce it as a side effect of a parser change — that is a separate decision.

