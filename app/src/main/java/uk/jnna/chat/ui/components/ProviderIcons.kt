package uk.jnna.chat.ui.components

import uk.jnna.chat.R

/**
 * Single source of truth mapping a built-in provider or preset display name to its icon drawable.
 *
 * Every provider this build can offer has a mark of its own; an endpoint the user added by hand
 * falls back to [R.drawable.provider_custom] (a terminal prompt) rather than a generic cloud, so
 * no row is left with a placeholder that says nothing about the provider.
 *
 * **Preset display names are matched literally.** The protocol-native presets are named
 * `OpenAI GPT` / `Grok (xAI)` / `Gemini (Google)` / `Claude (Anthropic)` / `小米 MiMo`, and they are
 * what the settings list passes in — matching only the bare vendor word (`"openai"`) sent all five
 * to the fallback icon, which is why every protocol-native row used to show a terminal prompt.
 */
fun providerIcon(name: String): Int = when (name.trim().lowercase()) {
    "google", "gemini", "gemini (google)" -> R.drawable.provider_google
    "openai", "openai gpt" -> R.drawable.provider_openai
    "anthropic", "claude", "claude (anthropic)" -> R.drawable.provider_anthropic
    "xai", "grok", "grok (xai)" -> R.drawable.provider_xai
    "mimo", "小米 mimo", "xiaomi mimo", "xiaomimimo" -> R.drawable.provider_mimo
    "deepseek" -> R.drawable.provider_deepseek
    "qwen", "通义千问", "通义" -> R.drawable.provider_qwen
    "kimi", "moonshot", "月之暗面" -> R.drawable.provider_kimi
    "groq" -> R.drawable.provider_groq
    "open router" -> R.drawable.provider_openrouter
    "opencode go" -> R.drawable.provider_opencode
    "zhipu", "zhipu glm", "智谱", "智谱 glm" -> R.drawable.provider_zhipu
    "doubao", "豆包", "volcengine", "火山引擎" -> R.drawable.provider_doubao
    "hunyuan", "腾讯混元", "混元" -> R.drawable.provider_hunyuan
    "minimax" -> R.drawable.provider_minimax
    "ernie", "wenxin", "文心一言", "文心" -> R.drawable.provider_wenxin
    "spark", "讯飞星火", "星火" -> R.drawable.provider_spark
    "step", "stepfun", "阶跃星辰", "阶跃" -> R.drawable.provider_step
    "siliconflow", "硅基流动" -> R.drawable.provider_siliconflow
    "ollama", "ollama 本地" -> R.drawable.provider_ollama
    else -> R.drawable.provider_custom
}
