package uk.jnna.chat.data

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import uk.jnna.chat.model.ModelThinkingCapability

/**
 * The one table of vendor request-body dialects.
 *
 * Every entry is transcribed from the vendor's own documentation, and the source page is named next
 * to the entry. **A field that cannot be traced to a documented page does not belong here** —
 * guessing is how a request silently stops working after a vendor update.
 *
 * Three rules the whole table depends on:
 *
 *  1. **Model-level overrides vendor-level.** One endpoint routinely serves models with different
 *     enums (TokenHub hosts Hy3, Hy4, DeepSeek and GLM; Ark hosts Doubao, DeepSeek and GLM;
 *     Moonshot ships K2.x with an object switch and K3 with an effort enum only). Every model-aware
 *     lookup falls back to the vendor default, so a brand-new model id still gets a usable slider.
 *  2. **An unlisted model never means "no control".** It falls back to the vendor entry, which is
 *     what every model got before this table existed.
 *  3. **Absent means absent.** When a vendor documents no value for a field, the entry sends
 *     nothing rather than a plausible-looking guess: an unknown enum is a 400, a missing field is
 *     the vendor's own default.
 */
internal object VendorDialectTable {

    private val table: Map<VendorFlavor, VendorDialect> = mapOf(
        VendorFlavor.DEEPSEEK to deepSeek(),
        VendorFlavor.HUNYUAN to hunyuan(),
        VendorFlavor.QWEN to qwen(),
        VendorFlavor.DOUBAO to doubao(),
        VendorFlavor.KIMI to kimi(),
        VendorFlavor.GLM to glm(),
        VendorFlavor.ERNIE to ernie(),
        VendorFlavor.SPARK to spark(),
        VendorFlavor.MINIMAX to minimax(),
        VendorFlavor.STEP to step(),
        VendorFlavor.OPENAI to openAi(),
        VendorFlavor.XAI to xAi(),
        VendorFlavor.MIMO to mimo(),
    )

    /**
     * Null for [VendorFlavor.AUTO] / [VendorFlavor.GENERIC] and for flavors with no rewriting at
     * all: the caller keeps the OpenAI-standard path.
     */
    fun of(flavor: VendorFlavor): VendorDialect? = table[flavor]

    /** The capability for one model of [flavor]: model-level entry, else the vendor default. */
    fun capabilityFor(flavor: VendorFlavor, modelId: String): ModelThinkingCapability =
        of(flavor)?.thinkingCapability?.invoke(modelId) ?: ModelThinkingCapability.Permissive

    // ── DeepSeek ──────────────────────────────────────────────────────────────
    // api-docs.deepseek.com/zh-cn/guides/thinking_mode + /api/create-chat-completion

    private fun deepSeek() = VendorDialect(
        flavor = VendorFlavor.DEEPSEEK,
        thinking = { ThinkingSpec.ObjectSwitch(effortField = EffortField.REASONING_EFFORT) },
        thinkingCapability = {
            ModelThinkingCapability(
                canDisableThinking = true,
                supportedEfforts = listOf("low", "high", "max"),
                supportsThinkingBudget = false,
                supportsEffortWithBudget = false,
            )
        },
        search = SearchSpec.ChatTools("deepseek_web_search"),
        token = TokenSpec(TokenField.MAX_TOKENS),
        sampling = { modelId ->
            val flash = modelId.contains("flash", ignoreCase = true)
            SamplingSpec(
                // "思考模式不支持 temperature、presence_penalty、frequency_penalty 参数…设置参数
                // 不会报错，但也不会生效" — a control that cannot work must not be sent.
                dropWhenThinking = buildSet {
                    add(SamplingField.TEMPERATURE)
                    add(SamplingField.PRESENCE_PENALTY)
                    add(SamplingField.FREQUENCY_PENALTY)
                    // v4-pro "思考模式下会忽略传入值（启用工具调用时固定为 0.95，否则固定为 1.0）".
                    if (!flash) add(SamplingField.TOP_P)
                },
                // create-chat-completion marks both penalties deprecated outright: "This parameter
                // is no longer supported. It will not take effect if you pass it to the API."
                dropAlways = setOf(
                    SamplingField.PRESENCE_PENALTY,
                    SamplingField.FREQUENCY_PENALTY,
                ),
                // flash "仅在思考模式下生效，有效取值范围为 0.95–1.0，低于 0.95 的取值会按 0.95 处理".
                topPWhenThinking = if (flash) 0.95f..1.0f else null,
            )
        },
        // The published many-to-one table, not nearest-effort: nearest-effort sends xhigh as max
        // and ultra as high, both of which the API maps differently.
        effortOverride = ::deepSeekOfficialEffort,
    )

    // ── Hunyuan / TokenHub ───────────────────────────────────────────────────
    // cloud.tencent.com/document/product/1823/131208 (深度思考) + /132358 (联网搜索)

    private fun hunyuan() = VendorDialect(
        flavor = VendorFlavor.HUNYUAN,
        thinking = {
            ThinkingSpec.EffortOnly(offValue = "no_think", offValueFor = ::hunyuanOffValue)
        },
        thinkingCapability = ::hunyuanCapability,
        search = SearchSpec.ChatBody(BodySearchField.WEB_SEARCH_OPTIONS) { enabled ->
            if (!enabled) {
                null
            } else {
                buildJsonObject {
                    put("enable", true)
                    // 联网搜索: search_source 可选 lite / standard，"不传时默认为标准版". Sending the
                    // documented default explicitly keeps the request self-describing.
                    put("search_source", "standard")
                }
            }
        },
        token = TokenSpec(TokenField.MAX_TOKENS),
        sampling = { SamplingSpec.Unrestricted },
    )

    /**
     * The effort value that turns thinking off, which differs per model family on TokenHub.
     *
     * Hy3 / Hy4 use `no_think`; the DeepSeek models served by the same host use `none`. A GLM model
     * has no effort-level off at all (it needs `thinking.type`), and the legacy `hunyuan-*` ids on
     * the pre-TokenHub OpenAI-compatible endpoint document no `reasoning_effort` whatsoever — both
     * return null, so no field is sent and the vendor default stays in charge instead of a 400.
     */
    private fun hunyuanOffValue(modelId: String): String? {
        val model = modelId.lowercase()
        return when {
            model.contains("hy3") || model.contains("hy4") -> "no_think"
            model.contains("deepseek") -> "none"
            else -> null
        }
    }

    private fun hunyuanCapability(modelId: String): ModelThinkingCapability {
        val model = modelId.lowercase()
        val efforts = when {
            // hy4 / hy4-flash: "默认 high，支持 high、no_think" — two states, not three.
            model.contains("hy4") -> listOf("high")
            // hy3: "默认 high，支持 low、high、no_think".
            model.contains("hy3") -> listOf("low", "high")
            // The DeepSeek and GLM models TokenHub hosts keep their own enums on this endpoint.
            model.contains("deepseek") || model.contains("glm") -> listOf("low", "high", "max")
            // Legacy hunyuan-* (product/1729/111007) documents enable_enhancement and friends, not
            // reasoning_effort: no effort field is sent and the off switch is withheld.
            else -> emptyList()
        }
        return ModelThinkingCapability(
            canDisableThinking = hunyuanOffValue(modelId) != null,
            supportedEfforts = efforts,
            supportsThinkingBudget = false,
            supportsEffortWithBudget = false,
        )
    }

    // ── Qwen / DashScope ─────────────────────────────────────────────────────
    // help.aliyun.com/zh/model-studio/qwen4-max-preview, /qwen-api-via-dashscope, /glm, /kimi-api-by-moonshot-ai

    private fun qwen() = VendorDialect(
        flavor = VendorFlavor.QWEN,
        thinking = { ThinkingSpec.EnableThinking() },
        thinkingCapability = ::qwenCapability,
        search = SearchSpec.ChatBody(BodySearchField.ENABLE_SEARCH) { enabled ->
            if (!enabled) {
                null
            } else {
                buildJsonObject {
                    put("search_strategy", "max")
                    // Documented source plumbing: without these two the endpoint searches but
                    // returns neither the result list nor the [1] markers the citation strip and
                    // the inline anchors are built from.
                    put("enable_source", true)
                    put("enable_citation", true)
                }
            }
        },
        // "max_tokens 即将废弃，新接入请使用 max_completion_tokens"; qwen4-max onwards the two are
        // equivalent, so the newer field is the one that keeps its meaning.
        token = TokenSpec(TokenField.MAX_COMPLETION_TOKENS, exclusive = true),
        sampling = { SamplingSpec.Unrestricted },
    )

    private fun qwenCapability(modelId: String): ModelThinkingCapability {
        val model = modelId.lowercase()
        // DashScope serves other vendors' models behind one host, each with its own effort enum and
        // its own thinking switch semantics.
        val efforts = when {
            model.contains("deepseek") -> listOf("low", "high", "max")
            model.contains("glm") -> listOf("low", "high", "max")
            // Kimi K2.x on DashScope takes enable_thinking only; K3 / K2.7-code are thinking-only.
            model.contains("kimi") -> emptyList()
            // qwen4-max: "可选择 low、medium 或 xhigh（默认）", and reasoning_effort must not be
            // combined with thinking_budget.
            else -> listOf("low", "medium", "xhigh")
        }
        val thinkingOnly = model.contains("kimi") &&
            (model.contains("k3") || model.contains("k2.7") || model.contains("k2-7"))
        return ModelThinkingCapability(
            canDisableThinking = !thinkingOnly,
            supportedEfforts = efforts,
            // deepseek-v4.1-flash "会忽略 thinking_budget 参数"; Kimi has none.
            supportsThinkingBudget = !model.contains("deepseek") && !model.contains("kimi"),
            supportsEffortWithBudget = false,
        )
    }

    // ── Doubao / Volcengine Ark ──────────────────────────────────────────────
    // docs.volcengine.com/docs/ark/model-parameter-support, ark.volcengine.com/.../chat-api,
    // ark.volcengine.com/region:cn-beijing/docs/context-management

    private fun doubao() = VendorDialect(
        flavor = VendorFlavor.DOUBAO,
        // 批量/应用 API: "thinking.type 取值范围：enabled，disabled，auto" — auto lets the model
        // decide per question. It is the only vendor in this table with a third state.
        thinking = {
            ThinkingSpec.ObjectSwitch(auto = "auto", effortField = EffortField.REASONING_EFFORT)
        },
        thinkingCapability = ::doubaoCapability,
        search = SearchSpec.None,
        // "max_tokens、max_completion_tokens 不可同时设置，会直接报错".
        token = TokenSpec(TokenField.MAX_COMPLETION_TOKENS, exclusive = true),
        sampling = ::doubaoSampling,
    )

    private fun doubaoCapability(modelId: String): ModelThinkingCapability {
        val model = modelId.lowercase()
        // The per-model table: Doubao's own models take four levels, while the DeepSeek and GLM
        // models Ark hosts keep their own enums on the same endpoint.
        val efforts = when {
            model.contains("deepseek-v4-pro-ga") || model.contains("deepseek-v4-flash-ga") ->
                listOf("minimal", "low", "high", "max")
            model.contains("glm-5-2") -> listOf("minimal", "high", "max")
            // doubao-seed-2-1-pro / -lite / -turbo / -evolving and 2-0-lite: minimal / low /
            // medium / high.
            else -> listOf("minimal", "low", "medium", "high")
        }
        return ModelThinkingCapability(
            canDisableThinking = true,
            supportedEfforts = efforts,
            supportsThinkingBudget = false,
            supportsEffortWithBudget = false,
            supportsAutoMode = true,
        )
    }

    private fun doubaoSampling(modelId: String): SamplingSpec {
        val model = modelId.lowercase()
        return when {
            // "kimi-k3-1-pro-261024 模型 temperature 参数取值固定为 1.0，传入其他取值会报错".
            model.contains("kimi-k3-1-pro") -> SamplingSpec(
                dropAlways = setOf(SamplingField.TEMPERATURE, SamplingField.TOP_P),
            )
            // "doubao-seed-2-0-pro-260215 模型 temperature 参数取值固定为 1.0，手动指定的参数值
            // 将被忽略" (top_p fixed at 0.95 the same way).
            model.contains("doubao-seed-2-0-pro") -> SamplingSpec(
                dropAlways = setOf(SamplingField.TEMPERATURE, SamplingField.TOP_P),
            )
            // "DeepSeek-V4.1-Flash 系列模型在思考模式下，temperature 参数不生效".
            model.contains("deepseek-v4-1-flash") -> SamplingSpec(
                dropWhenThinking = setOf(SamplingField.TEMPERATURE),
            )
            else -> SamplingSpec.Unrestricted
        }
    }

    // ── Kimi / Moonshot ──────────────────────────────────────────────────────
    // platform.kimi.ai/docs/api/models-overview, platform.kimi.com/docs/guide/kimi-k2-6-quickstart

    private fun kimi() = VendorDialect(
        flavor = VendorFlavor.KIMI,
        thinking = ::kimiThinking,
        thinkingCapability = ::kimiCapability,
        search = SearchSpec.ClientSide,
        token = TokenSpec(TokenField.MAX_TOKENS),
        sampling = {
            // Every K2.x and K3 model pins these: "Fixed means the parameter cannot be modified:
            // passing any other value returns an error, so do not pass it explicitly."
            SamplingSpec(
                dropAlways = setOf(
                    SamplingField.TEMPERATURE,
                    SamplingField.TOP_P,
                    SamplingField.PRESENCE_PENALTY,
                    SamplingField.FREQUENCY_PENALTY,
                ),
            )
        },
    )

    private fun kimiThinking(modelId: String): ThinkingSpec =
        if (modelId.contains("k2", ignoreCase = true)) {
            // K2.x exposes the object switch and has no effort enum at all.
            ThinkingSpec.ObjectSwitch(effortField = EffortField.NONE)
        } else {
            // K3 does not accept a `thinking` object; effort is the whole control and cannot be off.
            ThinkingSpec.EffortOnly(offValue = null)
        }

    private fun kimiCapability(modelId: String): ModelThinkingCapability {
        val model = modelId.lowercase()
        val k2 = model.contains("k2")
        // k2.7-code: "Thinking and Preserved Thinking are always on" — disabled is not a state it
        // has, so the off switch is withheld rather than sent as a rejected value.
        val alwaysOn = k2 && (model.contains("k2.7") || model.contains("k2-7"))
        return ModelThinkingCapability(
            canDisableThinking = k2 && !alwaysOn,
            // K2.x: reasoning_effort "Not supported"; K3: low / high / max, default max.
            supportedEfforts = if (k2) emptyList() else listOf("low", "high", "max"),
            supportsThinkingBudget = false,
            supportsEffortWithBudget = false,
        )
    }

    // ── GLM / Zhipu ──────────────────────────────────────────────────────────
    // docs.bigmodel.cn/cn/guide/start/concept-param, docs.z.ai/guides/overview/concept-param

    private fun glm() = VendorDialect(
        flavor = VendorFlavor.GLM,
        thinking = { ThinkingSpec.ObjectSwitch(effortField = EffortField.REASONING_EFFORT) },
        thinkingCapability = ::glmCapability,
        search = SearchSpec.ChatTools("web_search"),
        token = TokenSpec(TokenField.MAX_TOKENS),
        sampling = { SamplingSpec.Unrestricted },
    )

    private fun glmCapability(modelId: String): ModelThinkingCapability {
        val model = modelId.lowercase()
        val efforts = when {
            // GLM-5.2 takes all seven levels (none / minimal / low / medium / high / xhigh / max).
            model.contains("glm-5.2") -> listOf("minimal", "low", "medium", "high", "xhigh", "max")
            // GLM-5.1 and GLM-5 stop at xhigh ("最高，不支持 max").
            model.contains("glm-5.1") || Regex("glm-5(?![.0-9])").containsMatchIn(model) ->
                listOf("minimal", "low", "medium", "high", "xhigh")
            // GLM-5.3 / 5.3-Flash / 5.4: "仅支持 low / high / max 档位".
            model.contains("glm-5.3") || model.contains("glm-5.4") -> listOf("low", "high", "max")
            // Below 5.2 the effort parameter does not exist at all ("仅 GLM-5.2 及以上支持").
            else -> emptyList()
        }
        return ModelThinkingCapability(
            // GLM-5.3 / 5.3-Flash / 5.3-FlashX reject thinking.type=disabled outright.
            canDisableThinking = !model.contains("glm-5.3"),
            supportedEfforts = efforts,
            supportsThinkingBudget = false,
            supportsEffortWithBudget = false,
        )
    }

    // ── ERNIE / Baidu Qianfan ────────────────────────────────────────────────
    // cloud.baidu.com/doc/qianfan-docs/s/Wm95lyynv (深度思考, 页面更新 2026-12-04)

    private fun ernie() = VendorDialect(
        flavor = VendorFlavor.ERNIE,
        thinking = ::ernieThinking,
        thinkingCapability = ::ernieCapability,
        search = SearchSpec.ChatBody(BodySearchField.TOP_WEB_SEARCH) { enabled ->
            if (!enabled) {
                null
            } else {
                buildJsonObject {
                    put("enable", true)
                    put("enable_citation", true)
                }
            }
        },
        token = TokenSpec(TokenField.MAX_TOKENS),
        sampling = { SamplingSpec.Unrestricted },
    )

    /**
     * Qianfan splits its reasoning models across two different switches, so the shape is per model.
     *
     * The 深度思考 page keeps three separate 支持清单: `thinking` covers ernie-5.5-flash-preview,
     * ernie-light-dt-1.0 and the DeepSeek / GLM models the platform hosts, while ernie-5.1 appears
     * only under `enable_thinking` + `thinking_budget` (its example body sends `enable_thinking` and
     * `thinking_budget`, never a `thinking` object). Sending `thinking` to ernie-5.1 is a field the
     * endpoint does not document, which is exactly the 400 this table exists to prevent.
     */
    private fun ernieThinking(modelId: String): ThinkingSpec =
        if (modelId.contains("ernie-5.1", ignoreCase = true)) {
            ThinkingSpec.EnableThinking(effortField = EffortField.NONE)
        } else {
            ThinkingSpec.ObjectSwitch(effortField = EffortField.REASONING_EFFORT)
        }

    private fun ernieCapability(modelId: String): ModelThinkingCapability {
        val model = modelId.lowercase()
        return when {
            // ernie-5.1: `enable_thinking` (默认 false) + `thinking_budget` ("最小值为100"). It is
            // in neither the `thinking` nor the `reasoning_effort` 支持清单, so no effort is offered.
            model.contains("ernie-5.1") -> ModelThinkingCapability(
                canDisableThinking = true,
                supportedEfforts = emptyList(),
                supportsThinkingBudget = true,
                minBudgetTokens = 100,
                supportsEffortWithBudget = false,
            )
            // ernie-5.5-flash-preview: `thinking` switch plus reasoning_effort "默认为 high，取值范围
            // 为 low、medium、high". It is an ordinary mixed-reasoning model, not an always-thinking
            // one — the earlier entry withheld a switch the endpoint documents.
            model.contains("ernie-5.5-flash") -> ModelThinkingCapability(
                canDisableThinking = true,
                supportedEfforts = listOf("low", "medium", "high"),
                supportsThinkingBudget = false,
                supportsEffortWithBudget = false,
            )
            // ernie-light-dt-1.0: `thinking` switch plus reasoning_effort "默认值为 max，取值范围为
            // low、high、max".
            model.contains("ernie-light-dt") -> ModelThinkingCapability(
                canDisableThinking = true,
                supportedEfforts = listOf("low", "high", "max"),
                supportsThinkingBudget = false,
                supportsEffortWithBudget = false,
            )
            // GLM on Qianfan: glm-5.3 / glm-5.3-flash are "仅支持开启，不支持关闭", and no GLM model
            // appears in the reasoning_effort 支持清单 — so the switch stays on and no effort is sent.
            model.contains("glm-5.3") -> ModelThinkingCapability(
                canDisableThinking = false,
                supportedEfforts = emptyList(),
                supportsThinkingBudget = false,
                supportsEffortWithBudget = false,
            )
            model.contains("glm") -> ModelThinkingCapability(
                canDisableThinking = true,
                supportedEfforts = emptyList(),
                supportsThinkingBudget = false,
                supportsEffortWithBudget = false,
            )
            // Everything else, including the DeepSeek models Qianfan hosts (thinking + reasoning_effort
            // in the 支持清单, with DeepSeek's own low / high / max enum): the vendor default.
            else -> ModelThinkingCapability(
                canDisableThinking = true,
                supportedEfforts = listOf("low", "high", "max"),
                supportsThinkingBudget = false,
                supportsEffortWithBudget = false,
            )
        }
    }

    // ── Spark / iFlytek ──────────────────────────────────────────────────────
    // www.xfyun.cn/doc/spark/X1http.html (Spark-X2 http 协议, 2026-02-09)

    private fun spark() = VendorDialect(
        flavor = VendorFlavor.SPARK,
        // X2 reads only the thinking.type switch; it has no effort enum.
        thinking = { ThinkingSpec.ObjectSwitch(effortField = EffortField.NONE) },
        thinkingCapability = {
            ModelThinkingCapability(
                canDisableThinking = true,
                supportedEfforts = emptyList(),
                supportsThinkingBudget = false,
                supportsEffortWithBudget = false,
            )
        },
        search = SearchSpec.ChatTools("web_search"),
        token = TokenSpec(TokenField.MAX_TOKENS),
        sampling = { SamplingSpec.Unrestricted },
    )

    // ── MiniMax ──────────────────────────────────────────────────────────────
    // platform.minimaxi.com/docs/api-reference/text-openai-api

    private fun minimax() = VendorDialect(
        flavor = VendorFlavor.MINIMAX,
        // "thinking.type 可取 disabled 或 adaptive；省略时默认开启 thinking".
        thinking = {
            ThinkingSpec.ObjectSwitch(
                enabled = "adaptive",
                disabled = "disabled",
                // The OpenAI-compatible reference lists no reasoning_effort for MiniMax at all —
                // only thinking, stream_options, the two length fields, temperature, top_p, tools,
                // reasoning_split and service_tier. An undocumented enum is a 400, so none is sent.
                effortField = EffortField.NONE,
            )
        },
        thinkingCapability = { modelId ->
            val model = modelId.lowercase()
            ModelThinkingCapability(
                // "对于 M2.x 模型，thinking 无法关闭；即使传入 thinking: {"type": "disabled"}，thinking
                // 仍会保持开启" — the switch is withheld rather than sent as a value that does nothing.
                // The Flash line keeps its field-verified behaviour (disabled is rejected).
                canDisableThinking = !model.contains("m2") && !model.contains("flash"),
                // No effort field is documented, so no effort selector is offered.
                supportedEfforts = emptyList(),
                supportsThinkingBudget = false,
                supportsEffortWithBudget = false,
            )
        },
        search = SearchSpec.ResponsesApi,
        // "max_tokens 旧版生成长度限制参数；max_completion_tokens 生成长度限制参数，新接入建议
        // 使用此字段".
        token = TokenSpec(TokenField.MAX_COMPLETION_TOKENS, exclusive = true),
        // temperature [0, 2] and top_p 0.95 / 0.9 are ordinary parameters here, not pinned values.
        sampling = { SamplingSpec.Unrestricted },
    )

    // ── StepFun ──────────────────────────────────────────────────────────────

    private fun step() = VendorDialect(
        flavor = VendorFlavor.STEP,
        thinking = { ThinkingSpec.OutputConfig() },
        thinkingCapability = {
            ModelThinkingCapability(
                canDisableThinking = false,
                supportedEfforts = listOf("low", "medium", "high"),
                supportsThinkingBudget = false,
                supportsEffortWithBudget = false,
            )
        },
        search = SearchSpec.None,
        token = TokenSpec(TokenField.MAX_TOKENS),
        sampling = { SamplingSpec.Unrestricted },
    )

    // ── OpenAI ───────────────────────────────────────────────────────────────
    // developers.openai.com/api/docs/guides/tools-web-search (hosted `web_search` tool, Responses)
    // developers.openai.com/api/reference/resources/chat (reasoning_effort, max_completion_tokens)

    private fun openAi() = VendorDialect(
        flavor = VendorFlavor.OPENAI,
        // reasoning_effort carries the level and has no off value: an unknown string is a 400, so
        // "thinking off" omits the field and leaves the model default in charge.
        thinking = { ThinkingSpec.EffortPlain() },
        thinkingCapability = {
            ModelThinkingCapability(
                // The documented enum is none / low / medium / high plus the GPT-5-family `minimal`;
                // no value turns reasoning off, so the switch is withheld.
                canDisableThinking = false,
                supportedEfforts = listOf("minimal", "low", "medium", "high"),
                supportsThinkingBudget = false,
                supportsEffortWithBudget = false,
            )
        },
        // Search exists only as a hosted tool on /v1/responses — Chat Completions documents no
        // search field, which is why the Chat-side switch stays hidden for this flavor.
        search = SearchSpec.ResponsesApi,
        // `max_tokens` is deprecated for the reasoning models and incompatible with
        // `max_completion_tokens`, so the newer field replaces it.
        token = TokenSpec(TokenField.MAX_COMPLETION_TOKENS),
        sampling = { SamplingSpec.Unrestricted },
    )

    // ── xAI / Grok ───────────────────────────────────────────────────────────
    // docs.x.ai/developers/tools/web-search (hosted `web_search`, Responses)

    private fun xAi() = VendorDialect(
        flavor = VendorFlavor.XAI,
        thinking = { ThinkingSpec.EffortPlain() },
        thinkingCapability = {
            ModelThinkingCapability(
                // docs.x.ai documents reasoning_effort low / high only. **Unverified against a live
                // key** (batch §7): the model coverage of this enum is not published, so the two
                // documented levels are offered and nothing is invented.
                canDisableThinking = false,
                supportedEfforts = listOf("low", "high"),
                supportsThinkingBudget = false,
                supportsEffortWithBudget = false,
            )
        },
        // Live Search `search_parameters` is retired and deliberately never sent.
        search = SearchSpec.ResponsesApi,
        // **Unverified**: xAI's OpenAI-compatible reference still documents `max_tokens`; kept as
        // the legacy field until a live key confirms `max_completion_tokens` is accepted.
        token = TokenSpec(TokenField.MAX_TOKENS),
        sampling = { SamplingSpec.Unrestricted },
    )

    // ── Xiaomi MiMo ──────────────────────────────────────────────────────────
    // mimo.mi.com/docs/zh-CN/api/chat/responses-post

    private fun mimo() = VendorDialect(
        flavor = VendorFlavor.MIMO,
        // MiMo's Responses request takes `reasoning.effort`, and `none` is the documented off
        // value — so this is the effort-carries-on/off shape, not EffortPlain.
        thinking = { ThinkingSpec.EffortOnly(offValue = "none") },
        thinkingCapability = {
            ModelThinkingCapability(
                canDisableThinking = true,
                // One documented level, which renders as an on/off pair rather than a fake slider.
                supportedEfforts = listOf("low"),
                supportsThinkingBudget = false,
                supportsEffortWithBudget = false,
            )
        },
        // The search field shape is unverified (batch §7), so no switch and no body field.
        search = SearchSpec.None,
        // The official request example sends `max_completion_tokens`.
        token = TokenSpec(TokenField.MAX_COMPLETION_TOKENS),
        sampling = { SamplingSpec.Unrestricted },
    )
}
