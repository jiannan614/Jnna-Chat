package uk.jnna.chat.api

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import uk.jnna.chat.data.VendorFlavor
import uk.jnna.chat.util.Constants

private const val DEEPSEEK_WEB_SEARCH_TOOL = "deepseek_web_search"
private const val GLM_WEB_SEARCH_TOOL = "web_search"
private const val SPARK_WEB_SEARCH_TOOL = "web_search"
private const val DEEPSEEK_FLASH_MARKER = "flash"
private const val DEEPSEEK_HOST_MARKER = "deepseek"

/**
 * The hosted-search declaration for one generation, chosen by the vendor's transport.
 *
 * This used to sit inside `GenerationApiPathBuilder` and merged the vendor flags into the *tool*
 * object instead of a nested `web_search` object, so GLM received
 * `{"type":"web_search","enable":true}` and rejected it with `1214 Tools[0].web_search 不能为空`.
 * Keeping the wire shape in one testable function is what stops that from coming back.
 *
 * DeepSeek's `deepseek_web_search` is declared only for flash models on the DeepSeek endpoint:
 * the Pro model rejects the tool outright. MiniMax is absent on purpose — it has no Chat-side
 * search and is routed to the Responses transport instead.
 */
internal fun resolveHostedSearchTools(
    flavor: VendorFlavor,
    providerName: String,
    modelId: String,
    baseUrl: String?,
): List<ToolDefinition> = when (flavor) {
    VendorFlavor.DEEPSEEK -> {
        if (!modelId.contains(DEEPSEEK_FLASH_MARKER, ignoreCase = true)) return emptyList()
        // The built-in provider is named `DeepSeek`, but the same API is also reachable through a
        // user-defined OpenAI-compatible endpoint, so the base URL is accepted as proof of identity.
        val isDeepSeekEndpoint =
            providerName.equals(Constants.PROVIDER_DEEPSEEK, ignoreCase = true) ||
                baseUrl.orEmpty().contains(DEEPSEEK_HOST_MARKER, ignoreCase = true)
        if (!isDeepSeekEndpoint) return emptyList()
        listOf(ToolDefinition(type = DEEPSEEK_WEB_SEARCH_TOOL))
    }
    VendorFlavor.GLM -> listOf(
        ToolDefinition(
            type = GLM_WEB_SEARCH_TOOL,
            vendorConfig = buildJsonObject {
                put(
                    "web_search",
                    buildJsonObject {
                        put("enable", true)
                        // Required by the current API: without an engine the tool is accepted but
                        // never executed, and the model answers "I cannot access real time data".
                        // search_pro is the documented higher-quality engine; search_std is cheaper.
                        put("search_engine", "search_pro")
                        // Only with this does the answer carry [来源:ref_n] plus the top-level
                        // web_search[] source list the citation strip renders.
                        put("search_result", true)
                    },
                )
            },
        ),
    )
    VendorFlavor.SPARK -> listOf(
        ToolDefinition(
            type = SPARK_WEB_SEARCH_TOOL,
            vendorConfig = buildJsonObject {
                put(
                    "web_search",
                    buildJsonObject {
                        put("enable", true)
                        if (isSparkReasoningEndpoint(baseUrl)) {
                            // X2 / X1.5: the documented tool body is enable + search_mode.
                            put("search_mode", "deep")
                        } else {
                            // Returns the source title/address with the answer; without it Spark
                            // answers with no attribution at all.
                            put("show_ref_label", true)
                        }
                    },
                )
            },
        ),
    )
    else -> emptyList()
}

/**
 * True for the Spark reasoning endpoints, which document a different `web_search` payload than the
 * legacy general models.
 *
 * www.xfyun.cn/doc/spark/X1http.html (Spark-X2 http 协议, 2026-02-09): X2 is served at
 * `spark-api-open.xf-yun.com/x2` and X1.5 at `/v2`, both with `model: "spark-x"`, and the request
 * example declares `{"type":"web_search","web_search":{"enable":true,"search_mode":"deep"}}`. The
 * legacy `/v1` models (4.0Ultra, generalv3.5) instead need `show_ref_label` to return sources, so
 * the payload follows the path the provider is actually pointed at.
 */
private fun isSparkReasoningEndpoint(baseUrl: String?): Boolean {
    val url = baseUrl.orEmpty().lowercase()
    return url.contains("/x2") || url.contains("/v2")
}
