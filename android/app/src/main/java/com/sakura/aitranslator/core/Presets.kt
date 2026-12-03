package com.sakura.aitranslator.core

data class ScenePreset(
    val id: String,
    val label: String,
    val prompt: String,
    val builtin: Boolean,
)

object Presets {
    const val AUTO_SCENE_ID = "auto"
    const val AUTO_SCENE_LABEL = "自动判断（Jev）"
    const val DICTIONARY_SCENE_ID = "dictionary"

    val BUILTIN_SCENES: List<ScenePreset> = listOf(
        ScenePreset("general", "通用", "", true),
        ScenePreset("dictionary", "词典模式", "", true),
        ScenePreset(
            "academic",
            "学术论文",
            "使用严谨的学术书面语；专业术语采用学界通用译法，首次出现时在括号内保留英文原词；长句可按中文习惯断句，但不得增删信息。",
            true,
        ),
        ScenePreset(
            "technical",
            "技术文档",
            "面向工程师的技术文档风格：代码、命令、API 名称、文件路径、配置键名一律保留原文不翻译；术语采用业界通用译法；语言简洁准确，步骤清晰。",
            true,
        ),
        ScenePreset(
            "casual",
            "口语化",
            "使用自然流畅的口语化表达，像母语者日常说话一样翻译；避免书面腔和翻译腔，可适当拆分长句。",
            true,
        ),
        ScenePreset(
            "formal",
            "正式书面",
            "使用正式书面语，语法严谨、措辞得体，适合新闻、公文、商务信函等场景。",
            true,
        ),
    )

    fun allScenePresets(customScenes: List<CustomScene>): List<ScenePreset> =
        BUILTIN_SCENES + customScenes.map {
            ScenePreset(id = it.id, label = it.label, prompt = it.prompt, builtin = false)
        }

    fun getScene(sceneId: String, customScenes: List<CustomScene>): ScenePreset {
        BUILTIN_SCENES.find { it.id == sceneId }?.let { return it }
        customScenes.find { it.id == sceneId }?.let {
            return ScenePreset(id = it.id, label = it.label, prompt = it.prompt, builtin = false)
        }
        return BUILTIN_SCENES[0]
    }

    fun combineExtraPrompt(
        sceneId: String,
        customScenes: List<CustomScene>,
        supplementary: String,
    ): String {
        val sceneText = getScene(sceneId, customScenes).prompt.trim()
        val suppText = supplementary.trim()
        return listOf(sceneText, suppText).filter { it.isNotEmpty() }.joinToString("\n")
    }

    private val GLOSSARY_SEPARATORS = listOf("→", "->", "=", "\t")

    fun parseGlossary(text: String): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val earliest = GLOSSARY_SEPARATORS
                .mapNotNull { sep ->
                    val idx = line.indexOf(sep)
                    if (idx >= 0) idx to sep else null
                }
                .minByOrNull { it.first }
                ?: continue
            val (pos, sep) = earliest
            val term = line.substring(0, pos).trim()
            val value = line.substring(pos + sep.length).trim()
            if (term.isNotEmpty() && value.isNotEmpty()) {
                result[term] = value
            }
            if (result.size >= ConfigConstants.GLOSSARY_MAX) break
        }
        return result
    }

    fun formatGlossary(glossary: Map<String, String>): String =
        glossary.entries.joinToString("\n") { (k, v) -> "$k = $v" }
}
