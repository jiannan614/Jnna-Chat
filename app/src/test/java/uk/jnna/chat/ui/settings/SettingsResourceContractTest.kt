package uk.jnna.chat.ui.settings

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import uk.jnna.chat.ui.theme.GlassFamily
import uk.jnna.chat.ui.theme.GlassStyle
import uk.jnna.chat.ui.theme.glassMaterialSpec

class SettingsResourceContractTest {
    @Test
    fun anthropicCacheControlsFollowProviderScopeAndAppearanceInteractions() {
        val detail = readSettingsSource("SettingsProviderDetailPage.kt")
        val gate = "if (isAnthropicProtocolProvider(currentName, customProviders))"
        val apiKeys = readSettingsSource("ProviderApiKeysSettings.kt")
        val keysPosition = detail.indexOf("ProviderApiKeysSettings(")
        assertTrue(keysPosition >= 0 && detail.indexOf(gate) > keysPosition)
        assertTrue(apiKeys.contains("R.string.provider_api_keys"))
        val controls = detail.substringAfter(gate).substringBefore("if (showDocFab)")
        assertTrue(controls.contains("R.string.advanced_title"))
        assertTrue(controls.contains("customConfig?.providerId ?: currentName"))
        assertTrue(controls.contains("Switch(checked = cacheEnabled, onCheckedChange = null)"))
        assertTrue(controls.contains("role = Role.Switch"))
        assertTrue(controls.contains("setAnthropicCacheEnabled(providerId, it)"))
        assertTrue(controls.indexOf("if (cacheEnabled)") < controls.indexOf("R.string.provider_cache_duration"))
        assertTrue(controls.contains("listOf(\"5m\", \"1h\")"))
        assertTrue(controls.contains("setAnthropicCacheTtl(providerId, ttl)"))
        assertTrue(controls.contains("Modifier.clickable { expanded = true }"))
        assertTrue(controls.contains("if (cacheTtl == ttl)"))
        assertTrue(controls.contains("Icons.Default.Check"))
        assertTrue(controls.contains("MaterialTheme.colorScheme.surfaceContainer"))
        assertTrue(controls.contains("tonalElevation = 16.dp"))
        assertTrue(controls.contains("AgoraDropdownMenu("))
        assertFalse(controls.contains("R.string.save"))
        val resources = locateResourceDirectory()
        val defaults = readStringValues(File(resources, "values"))
        assertEquals("Cache", defaults["provider_cache"])
        assertEquals("Cache Duration", defaults["provider_cache_duration"])
        val keys = setOf("provider_cache", "provider_cache_desc", "provider_cache_duration", "provider_cache_duration_desc")
        resources.listFiles().orEmpty().filter { File(it, "strings.xml").isFile }.forEach { locale ->
            val values = readStringValues(locale)
            assertTrue(locale.name, keys.all { !values[it].isNullOrBlank() })
            if (locale.name != "values") {
                assertTrue(locale.name, values["provider_cache_desc"] != defaults["provider_cache_desc"])
                assertTrue(locale.name, values["provider_cache_duration_desc"] != defaults["provider_cache_duration_desc"])
            }
        }
    }
    @Test
    fun localizedStringKeysMatchDefaultResources() {
        val resourceDirectory = locateResourceDirectory()
        val defaultKeys = readStringKeys(File(resourceDirectory, "values"))
        val localeDirectoryPattern = Regex("""values-[a-z]{2,3}(?:-r[A-Z]{2})?""")
        val localeDirectories = resourceDirectory.listFiles()
            .orEmpty()
            .filter { it.isDirectory && localeDirectoryPattern.matches(it.name) }

        assertTrue("No localized resource directories found", localeDirectories.isNotEmpty())
        localeDirectories.forEach { localeDirectory ->
            val missingKeys = defaultKeys - readStringKeys(localeDirectory)
            assertTrue(
                "${localeDirectory.name} is missing: ${missingKeys.sorted().joinToString()}",
                missingKeys.isEmpty(),
            )
        }
    }

    @Test
    fun englishSettingsDestinationTitlesFollowTheGlobalTitleCaseContract() {
        val values = readStringValues(File(locateResourceDirectory(), "values"))
        val expected = linkedMapOf(
            "settings_title" to "Settings",
            "settings_provider" to "Providers",
            "models_title" to "Models",
            "generation_title" to "Generation",
            "context_title" to "Context",
            "settings_title_gen" to "Title Generation",
            "prompts_title" to "System Prompts",
            "prompts_edit_title" to "Edit System Prompt",
            "prompts_add_title" to "Add System Prompt",
            "settings_transcription" to "Image Transcription",
            "settings_image_gen" to "Image Generation",
            "search_title" to "Conversation Search",
            "web_search_title" to "Web Search",
            "shell_title" to "Shell",
            "sandbox_mgmt_title" to "Sandbox Management",
            "memory_title" to "Memory",
            "appearance_title" to "Appearance",
            "language_title" to "Language",
            "settings_data_control" to "Data Control",
            "settings_proxy" to "Proxy",
            "developer_options_title" to "Developer Options",
            "about_title" to "About",
            "claude_import_title" to "Import from Claude",
            "openai_service_tier_title" to "Service Tier",
        )
        expected.forEach { (key, title) ->
            assertEquals("English title resource $key", title, values[key])
        }
    }

    @Test
    fun englishSettingsSurfaceTitlesFollowTheGlobalTitleCaseContract() {
        val values = readStringValues(File(locateResourceDirectory(), "values"))
        val expected = linkedMapOf(
            "secret_show" to "Show Value",
            "secret_hide" to "Hide Value",
            "image_gen_show_all" to "Show All Models",
            "prompts_template_title" to "Choose a Template",
            "prompts_empty_title" to "No System Prompts",
            "template_move_up" to "Move Up",
            "template_move_down" to "Move Down",
            "models_clear_search" to "Clear Model Search",
            "context_compact" to "Context Compact",
            "context_compact_auto" to "Automatic Compact",
            "context_compact_model" to "Compact Model",
            "context_compact_prompt" to "Compact Prompt",
            "context_compact_select_model" to "Select Compact Model",
            "context_compact_retain" to "Recent Messages to Keep",
            "context_compact_threshold" to "Automatic Compact Threshold",
            "settings_developer" to "Developer Options",
            "developer_options_capture" to "Diagnostic Capture",
            "developer_options_disable_title" to "Turn Off Developer Options?",
            "developer_options_clear_diagnostics" to "Clear Diagnostic Session?",
            "developer_options_clear_diagnostics_action" to "Clear Diagnostic Session",
            "developer_options_capture_scroll_to_top" to "Scroll to Top",
            "developer_options_capture_scroll_to_bottom" to "Scroll to Bottom",
            "developer_options_export_share_title" to "Share Jnna Diagnostic Bundle",
        )
        expected.forEach { (key, title) ->
            assertEquals("English settings surface resource $key", title, values[key])
        }
    }

    @Test
    fun englishDiagnosticCaptureCopyUsesFinalPrivacyAndCapacityContract() {
        val values = readStringValues(File(locateResourceDirectory(), "values"))

        assertEquals(
            "Capture incomplete · 64 MiB limit reached",
            values["developer_options_capture_capacity_incomplete"],
        )
        assertEquals(
            "Export Redacted JSON",
            values["developer_options_capture_export_redacted_json"],
        )
        assertEquals(
            "Export Summary Text",
            values["developer_options_capture_export_summary_text"],
        )
        assertFalse(values.containsKey("developer_options_capture_export_raw_json"))
        assertFalse(values.containsKey("developer_options_capture_jump_latest"))
    }

    @Test
    fun englishAppearanceTitlesFollowTheGlobalTitleCaseContract() {
        val values = readStringValues(File(locateResourceDirectory(), "values"))
        val expected = linkedMapOf(
            "appearance_theme_color" to "Theme & Color",
            "appearance_motion_feedback" to "Motion & Feedback",
            "appearance_chat_display" to "Chat Display",
            "theme_mode" to "Theme Mode",
            "theme_mode_light" to "Light",
            "theme_mode_dark" to "Dark",
            "theme_mode_follow_device" to "Follow Device",
            "dynamic_color" to "Dynamic Color",
            "color_scheme" to "Color Scheme",
            "scheme_style" to "Scheme Style",
            "blur_effects" to "Blur Effects",
            "dynamic_backdrop" to "Animated Color Backdrop",
            "liquid_glass" to "Liquid Glass",
            "reduce_motion" to "Reduce Motion",
            "haptic_feedback" to "Haptic Feedback",
            "stick_to_bottom" to "Stick to Bottom",
            "parse_inline_dollar_math" to "Parse $…$ as Inline Math",
            "tool_call_display_mode" to "Thinking & Tool Blocks",
            "tool_call_display_mode_timeline" to "Timeline",
            "tool_call_display_mode_grouped_timeline" to "Grouped",
            "tool_call_display_mode_compact" to "Compact",
            "thinking_segment_display_mode" to "Thinking Segments",
            "thinking_segment_display_card" to "Card",
            "thinking_segment_display_bottom_sheet" to "Bottom Sheet",
            "auto_expand_active_group" to "Auto-Expand Active Group",
            "font_title" to "Font",
            "font_app_default" to "App Default",
            "font_system_default" to "System Default",
            "font_custom" to "Custom Font",
        )
        expected.forEach { (key, title) ->
            assertEquals("English Appearance title resource $key", title, values[key])
        }
    }

    @Test
    fun animatedColorBackdropIsOffByDefaultAndListedAfterAcrylicGlass() {
        val effects = readSettingsSource("AppearanceEffectsSettings.kt")
        val manager = readAppSource("data/SettingsManager.kt")

        assertTrue(manager.contains("it[DYNAMIC_BACKDROP] ?: false"))
        assertTrue(effects.contains("R.string.dynamic_backdrop"))
        val backdrop = effects.indexOf("R.string.dynamic_backdrop")
        // The material picker is the first row of the group now, so the backdrop switch has to sit
        // after it and before the bubble row.
        assertTrue(backdrop > effects.indexOf("R.string.glass_material_title"))
        assertTrue(backdrop < effects.indexOf("R.string.message_bubbles"))
        assertTrue(effects.contains("setDynamicBackdrop(!dynamicBackdrop)"))
    }

    @Test
    fun animatedColorBackdropFallsBackToTheStillFieldWhenMotionIsReduced() {
        val design = readAppSource("ui/theme/GlassDesign.kt")

        assertTrue(
            design.contains(
                "effects.dynamicBackdrop && LocalAgoraMotionPolicy.current.allowContinuousMotion",
            ),
        )
        assertTrue(design.contains("if (!animate)"))
        assertTrue(design.contains("if (effects.glassEnabled || effects.dynamicBackdrop)"))
    }

    @Test
    fun sixGlassMaterialsShareTwoPaintersAndOneSpecTable() {
        val design = readAppSource("ui/theme/GlassDesign.kt")
        val specSource = readAppSource("ui/theme/GlassMaterialSpec.kt")
        val material = readAppSource("ui/theme/GlassMaterial.kt")
        val liquid = readAppSource("ui/theme/LiquidGlass.kt")
        val acrylic = readAppSource("ui/theme/AcrylicGlass.kt")
        val effects = readSettingsSource("AppearanceEffectsSettings.kt")
        val manager = readAppSource("data/SettingsManager.kt")

        // The old contract asserted the shape of a historical patch ("there is exactly one
        // material"), so it shattered the moment a second material became possible. What actually
        // has to hold is: many materials, two painters, one table, and no numbers left in a painter.

        // 1. Six materials, each resolving to its own spec, and each spec naming its painter.
        assertEquals(6, GlassStyle.entries.size)
        GlassStyle.entries.forEach { style ->
            assertEquals(style, glassMaterialSpec(style).style)
        }
        assertEquals(
            setOf(GlassStyle.LIQUID, GlassStyle.CLEAR, GlassStyle.FROSTED),
            GlassStyle.entries.filter { glassMaterialSpec(it).family == GlassFamily.REFRACTIVE }
                .toSet(),
        )
        assertEquals(
            setOf(GlassStyle.ACRYLIC, GlassStyle.PAPER, GlassStyle.METAL),
            GlassStyle.entries.filter { glassMaterialSpec(it).family == GlassFamily.FILM }.toSet(),
        )
        assertTrue(specSource.contains("internal fun glassMaterialSpec(style: GlassStyle)"))

        // 2. The dispatcher hands the whole intent to both painters — a parameter can no longer be
        // dropped on the way to the film branch (#44).
        assertTrue(design.contains("GlassFamily.FILM -> this.acrylicSurface(intent, spec)"))
        assertTrue(
            design.contains("GlassFamily.REFRACTIVE -> this.then(liquidGlassSurface(intent, spec))"),
        )

        // 3. No tuning left in a painter: every number comes from the spec.
        assertFalse(liquid.contains("GlassBloomHeight"))
        assertFalse(liquid.contains("rimStrength("))
        assertFalse(liquid.contains("private fun pressGive"))
        assertFalse(liquid.contains("0.65f"))
        assertFalse(liquid.contains("0.13f"))
        assertFalse(acrylic.contains("0.78f"))
        assertFalse(acrylic.contains("0.86f"))
        assertFalse(acrylic.contains("0.94f"))
        assertFalse(acrylic.contains("0.82f"))
        assertFalse(material.contains("LIGHT_THINNER"))
        assertFalse(material.contains("BLURRED_RELIEF"))
        assertFalse(material.contains("SLICE_BLUR_RELIEF"))

        // 4. The frosted renderer's leftovers are gone for good: no third ground, no orphan prose.
        assertFalse(material.contains("GlassGround.FROST"))
        assertFalse(material.contains("three grounds"))

        // 5. Every material has a row, and the material list is the only way to reach one.
        listOf(
            "glass_style_off",
            "glass_style_liquid",
            "glass_style_acrylic",
            "glass_style_frosted",
            "glass_style_clear",
            "glass_style_paper",
            "glass_style_metal",
        ).forEach { key ->
            assertTrue("missing material row: $key", effects.contains("R.string.$key"))
        }
        // The materials are one row behind a picker now, not seven radio rows: the long list pushed
        // the real switches off the page and made every material look like its own feature.
        assertTrue(effects.contains("AgoraDropdownMenu("))
        assertFalse(effects.contains("RadioButton("))

        // 6. History that must not come back: a second master switch, or a settings reset that
        // silently turns the whole app back into acrylic.
        assertFalse(design.contains("acrylicAlphas"))
        assertFalse(design.contains("liquid: Boolean = true"))
        assertFalse(design.contains("liquid = false"))
        assertFalse(design.contains("liquidGlassEnabled"))
        assertFalse(effects.contains("R.string.liquid_glass"))
        // The stored key survives for settings import, but nothing reads it any more.
        assertTrue(manager.contains("LIQUID_GLASS_ENABLED"))
    }

    @Test
    fun overlayPanelsAreFrostedInsteadOfFlatOrFullyTransparent() {
        val design = readAppSource("ui/theme/GlassDesign.kt")
        val models = readAppSource("ui/settings/SettingsModelsPresentation.kt")
        val twoPane = readAppSource("ui/settings/SettingsTwoPane.kt")
        val capture = readAppSource("ui/settings/SettingsDeveloperCapturePage.kt")
        val prompts = readAppSource("ui/settings/SettingsPromptsPage.kt")

        assertTrue(design.contains("internal fun Modifier.agoraSheetGlass("))
        // Settings cards refract the wallpaper when there is one (`refract = true`) but stay
        // ambient when there is not, so they never fall back to dense frost.
        assertTrue(models.contains(".glassSurface(shape, GlassWeight.PANEL, refract = true)"))
        assertTrue(twoPane.contains(".glassSurface(shape, GlassWeight.PANEL, refract = true)"))
        assertTrue(capture.contains(
            ".glassSurface(RoundedCornerShape(24.dp), GlassWeight.PANEL, refract = true)",
        ))
        // Sheets go through the shared shell, which owns the pane, the window setup and the blur.
        assertTrue(prompts.contains("AgoraModalBottomSheet("))
        // Unselected navigation items and page backgrounds stay transparent on purpose.
        assertTrue(twoPane.contains("Color.Transparent"))
    }

    @Test
    fun modalSheetPaintsItsMaterialOnThePaneNotOnTheWindow() {
        val shell = readAppSource("ui/components/AgoraModalBottomSheet.kt")
        // Material3 applies ModalBottomSheet's `modifier` to the window-filling box. Material there
        // painted a plate over the whole screen (and ran a full-screen blur under glass), which is
        // exactly the "sheet opens as a transparent slab with the background above the screen"
        // failure. The pane has to be its own composable inside the content.
        assertTrue(shell.contains("modifier = modifier,"))
        assertFalse(shell.contains("modifier.agoraSheetGlass"))
        assertTrue(shell.contains(".agoraSheetGlass(behindBlurred = blurred)"))
        assertTrue(shell.contains("contentWindowInsets = { WindowInsets(0) }"))
        // The sheet's own insets used to pad the content; with them zeroed the pane keeps its own.
        assertTrue(shell.contains("BottomSheetDefaults.DragHandle()"))
    }

    @Test
    fun liquidGlassKeepsItsStillMaterialWhenMotionIsReduced() {
        val liquid = readAppSource("ui/theme/LiquidGlass.kt")

        assertTrue(liquid.contains("LocalAgoraMotionPolicy.current.allowContinuousMotion"))
        assertFalse(liquid.contains("rememberInfiniteTransition"))
        assertTrue(liquid.contains("drawWallpaperSlice"))
        // The slice is drawn on the REFRACT ground, which `backdrop` and `refract` both select.
        assertTrue(liquid.contains("if (paint.ground == GlassGround.REFRACT && wallpaper != null)"))
    }

    @Test
    fun providerDocumentationEntryBelongsToTheDetailEditor() {
        val providerList = readSettingsSource("SettingsProviderPage.kt")
        val providerDetail = readSettingsSource("SettingsProviderDetailPage.kt")

        // Both the list and the detail screen expose the manual now; the detail screen additionally
        // reserves bottom space so the FAB cannot cover the last field.
        assertTrue(providerList.contains("DocumentationFab(\"provider.md\")"))
        assertTrue(providerList.contains("showDocumentationFab.collectAsState()"))
        assertTrue(providerDetail.contains(
            "val showDocFab by viewModel.settings.showDocumentationFab.collectAsState()",
        ))
        assertTrue(providerDetail.contains(
            "floatingActionButton = { if (showDocFab) DocumentationFab(\"provider.md\") }",
        ))
        assertTrue(providerDetail.contains(
            "if (showDocFab) Spacer(modifier = Modifier.height(80.dp))",
        ))
    }

    private fun assertArcFlagsAreSeparated(pathData: String) {
        val number = """[+-]?(?:\d+(?:\.\d+)?|\.\d+)"""
        val arcCommand = Regex(
            """(?i)(?<![A-Za-z])a\s+$number\s+$number\s+$number\s+[01]\s+[01]\s+$number\s+$number""",
        )
        val arcMarker = Regex("""(?i)(?<![A-Za-z])a(?=\s)""")
        val commandCount = arcMarker.findAll(pathData).count()
        val normalizedCount = arcCommand.findAll(pathData).count()

        assertTrue("Expected at least one arc command in: $pathData", commandCount > 0)
        assertEquals(
            "Every arc command must use separate large-arc and sweep flag tokens",
            commandCount,
            normalizedCount,
        )
        assertFalse("Compact 00- arc flags are forbidden", pathData.contains("00-"))
        assertFalse("Compact 01- arc flags are forbidden", pathData.contains("01-"))
    }

    private fun readStringKeys(directory: File): Set<String> =
        directory.listFiles { file -> file.isFile && file.extension == "xml" }
            .orEmpty()
            .flatMap { file ->
                parse(file)
                    .getElementsByTagName("string")
                    .let { nodes ->
                        (0 until nodes.length).mapNotNull { index ->
                            (nodes.item(index) as? Element)
                                ?.getAttribute("name")
                                ?.takeIf(String::isNotBlank)
                        }
                    }
            }
            .toSet()

    private fun readStringValues(directory: File): Map<String, String> =
        directory.listFiles { file -> file.isFile && file.extension == "xml" }
            .orEmpty()
            .flatMap { file ->
                parse(file).getElementsByTagName("string").let { nodes ->
                    (0 until nodes.length).mapNotNull { index ->
                        (nodes.item(index) as? Element)?.let { element ->
                            element.getAttribute("name")
                                .takeIf(String::isNotBlank)
                                ?.let { it to element.textContent.orEmpty() }
                        }
                    }
                }
            }
            .toMap()

    private fun readVectorPaths(file: File): List<VectorPath> {
        assertTrue("Missing vector resource: ${file.path}", file.isFile)
        val nodes = parse(file).getElementsByTagName("path")
        return (0 until nodes.length).map { index ->
            val element = nodes.item(index) as Element
            VectorPath(
                fillType = element.getAttributeNS(ANDROID_NAMESPACE, "fillType"),
                pathData = element.getAttributeNS(ANDROID_NAMESPACE, "pathData"),
            )
        }
    }

    private fun readSingleGroupTransform(file: File): GroupTransform {
        val nodes = parse(file).getElementsByTagName("group")
        assertEquals("Expected one safety-inset group in ${file.name}", 1, nodes.length)
        val element = nodes.item(0) as Element
        return GroupTransform(
            pivotX = element.androidFloat("pivotX"),
            pivotY = element.androidFloat("pivotY"),
            scaleX = element.androidFloat("scaleX"),
            scaleY = element.androidFloat("scaleY"),
        )
    }

    private fun Element.androidFloat(name: String): Float =
        getAttributeNS(ANDROID_NAMESPACE, name).toFloat()

    private fun parse(file: File) =
        DocumentBuilderFactory.newInstance()
            .apply { isNamespaceAware = true }
            .newDocumentBuilder()
            .parse(file)

    private fun readAppSource(relativePath: String): String {
        val file = File(
            locateResourceDirectory().parentFile,
            "java/uk/jnna/chat/$relativePath",
        )
        assertTrue("Missing app source: ${file.path}", file.isFile)
        return file.readText()
    }

    private fun readSettingsSource(fileName: String): String {
        val file = File(
            locateResourceDirectory().parentFile,
            "java/uk/jnna/chat/ui/settings/$fileName",
        )
        assertTrue("Missing Settings source: ${file.path}", file.isFile)
        return file.readText()
    }

    private fun locateResourceDirectory(): File {
        var cursor: File? = File(System.getProperty("user.dir")).canonicalFile
        repeat(8) {
            val directory = checkNotNull(cursor)
            val candidates = listOf(
                File(directory, "app/src/main/res"),
                File(directory, "src/main/res"),
            )
            candidates.firstOrNull(File::isDirectory)?.let { return it }
            cursor = directory.parentFile
        }
        error("Unable to locate app/src/main/res from ${System.getProperty("user.dir")}")
    }

    private data class VectorPath(
        val fillType: String,
        val pathData: String,
    )

    private data class GroupTransform(
        val pivotX: Float,
        val pivotY: Float,
        val scaleX: Float,
        val scaleY: Float,
    )

    private companion object {
        const val ANDROID_NAMESPACE = "http://schemas.android.com/apk/res/android"
    }
}
