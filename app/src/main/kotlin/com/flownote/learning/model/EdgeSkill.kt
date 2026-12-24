package com.flownote.learning.model

import org.json.JSONObject

data class SkillParamSpec(val name: String, val type: String, val description: String, val required: Boolean)

data class EdgeSkillSpec(
    val name: String,
    val title: String,
    val description: String,
    val engine: String,
    val params: List<SkillParamSpec>,
    val sideEffect: Boolean = false
)

data class SkillCall(val id: String, val name: String, val arguments: String)

data class SkillResult(val callId: String, val name: String, val ok: Boolean, val content: String, val note: String)

data class SkillContext(val sessions: List<StudySession>, val activeId: String)

data class SkillRunResult(
    val ok: Boolean,
    val answer: String,
    val calledSkills: List<String>,
    val skillNotes: List<String>,
    val degraded: Boolean,
    val error: String
)

object EdgeSkillRegistry {
    fun specs(): List<EdgeSkillSpec> = listOf(
        EdgeSkillSpec(
            name = "edge_ocr",
            title = t("端侧文字识别（OCR）"),
            description = t("识别设备本地图片中的文字（板书、讲义、试卷照片）。参数 uri 为图片本地 URI。优先在设备端离线识别；端侧不可用时仅在已配置云端大模型的情况下回退云端视觉识别，此时会上传图片。"),
            engine = t("ML Kit · 端侧离线 OCR（失败时按配置回退云端视觉模型）"),
            params = listOf(SkillParamSpec("uri", "string", t("待识别图片的本地 URI，例如 file://..."), true))
        ),
        EdgeSkillSpec(
            name = "edge_nlp_terms",
            title = t("端侧分词与实体抽取"),
            description = t("对一段中文文本做分词与实体抽取，返回术语、实体标签、词数。Android 无内置中文 NLP：已配置云端时由云端抽取（会上传文本），未配置时如实返回不可用。"),
            engine = t("端侧规则分词 + 在线大模型实体抽取（Android 无内置中文 NLP）"),
            params = listOf(SkillParamSpec("text", "string", t("待分析的中文文本"), true))
        ),
        EdgeSkillSpec(
            name = "edge_read_aloud",
            title = t("端侧语音朗读（TTS）"),
            description = t("把一段文本用设备端语音引擎朗读出来，适合听觉型学习者。返回是否成功，不产生文本。"),
            engine = t("Android TextToSpeech · 端侧离线朗读"),
            sideEffect = true,
            params = listOf(SkillParamSpec("text", "string", t("要朗读的文本"), true))
        ),
        EdgeSkillSpec(
            name = "edge_note_stats",
            title = t("本机笔记统计"),
            description = t("统计本机当前学习会话的笔记数、来源分布、待确认条数、术语频次。纯端侧数值统计，不含任何语义生成，用于了解用户已有记录。"),
            engine = t("本机规则统计（无模型）"),
            params = emptyList()
        )
    )

    fun tools(): List<LLMToolSpec> {
        return specs().map { spec ->
            val properties = LinkedHashMap<String, LLMToolProperty>()
            val required = ArrayList<String>()
            for (p in spec.params) {
                properties[p.name] = LLMToolProperty(p.type, p.description)
                if (p.required) required.add(p.name)
            }
            LLMToolSpec(
                type = "function",
                function = LLMToolFunction(
                    name = spec.name,
                    description = spec.description + t("【端侧执行 · ") + spec.engine + t("】"),
                    parameters = LLMToolParameters("object", properties, required)
                )
            )
        }
    }

    fun describe(): String {
        val sb = StringBuilder()
        sb.append(t("以下是可由你决定调用的辅助技能（统计与朗读在本机执行；OCR/分词在端侧不可用时可能调用已配置的云端服务，详见各技能说明）：")).append("\n")
        for (spec in specs()) {
            sb.append("- ").append(spec.name).append("：").append(spec.description).append("\n")
        }
        sb.append(t("若当前模型不支持工具调用，请直接基于对话内容回答，不要虚构技能执行结果。"))
        return sb.toString()
    }

    fun find(name: String): EdgeSkillSpec? = specs().firstOrNull { it.name == name }
}

object SkillExecutor {
    /** 执行前校验技能名、JSON 参数与必填参数；通过时返回 null，否则返回明确失败原因。 */
    fun precheck(call: SkillCall): String? {
        val spec = EdgeSkillRegistry.find(call.name) ?: return t("未知技能：") + call.name
        val args = try {
            JSONObject(call.arguments)
        } catch (e: Exception) {
            return t("参数不是合法 JSON")
        }
        for (p in spec.params) {
            if (p.required) {
                val value = args.opt(p.name) as? String
                if (value == null || value.trim().isEmpty()) {
                    return t("缺少必填参数：") + p.name
                }
            }
        }
        return null
    }

    suspend fun execute(call: SkillCall, ctx: SkillContext): SkillResult {
        val spec = EdgeSkillRegistry.find(call.name) ?: return SkillResult(
            call.id, call.name, false, t("未知技能：") + call.name, t("未执行")
        )
        val args = try {
            JSONObject(call.arguments)
        } catch (e: Exception) {
            return fail(call, spec, t("参数不是合法 JSON"))
        }
        val invalid = precheck(call)
        if (invalid != null) return fail(call, spec, invalid)
        return when (call.name) {
            "edge_ocr" -> runOcr(call, spec, args, ctx)
            "edge_nlp_terms" -> runNlp(call, spec, args)
            "edge_read_aloud" -> runTts(call, spec, args)
            else -> runNoteStats(call, spec, ctx)
        }
    }

    private fun stringArg(args: JSONObject, name: String): String = args.opt(name) as? String ?: ""

    private suspend fun runOcr(call: SkillCall, spec: EdgeSkillSpec, args: JSONObject, ctx: SkillContext): SkillResult {
        val uri = stringArg(args, "uri")
        if (uri.isEmpty()) return fail(call, spec, t("缺少 uri 参数"))
        var allowed = false
        for (s in ctx.sessions) {
            for (n in s.notes) {
                if (n.mediaUri.isNotEmpty() && n.mediaUri == uri) {
                    allowed = true
                    break
                }
            }
            if (allowed) break
        }
        if (!allowed) return fail(call, spec, t("仅支持识别本机笔记中已有的图片"))
        val result = AICapabilityService.recognizeImage(uri)
        if (!result.success) return fail(call, spec, result.message)
        return SkillResult(
            call.id, call.name, true,
            if (result.text.isNotEmpty()) result.text else t("（图片中未识别到文字）"),
            spec.engine
        )
    }

    private suspend fun runNlp(call: SkillCall, spec: EdgeSkillSpec, args: JSONObject): SkillResult {
        val text = stringArg(args, "text")
        if (text.isEmpty()) return fail(call, spec, t("缺少 text 参数"))
        val analysis = NlpService.analyze(text, featureKey = LLM_FEATURE_PROFILE_QA)
        if (!analysis.ok) return fail(call, spec, analysis.reason)
        val content = t(
            "分词 {0} 词；术语：{1}；实体标签：{2}；说明：{3}",
            analysis.wordCount.toString(),
            analysis.terms.joinToString(t("、")),
            analysis.tags.joinToString(t("、")),
            analysis.reason
        )
        return SkillResult(call.id, call.name, true, content, spec.engine)
    }

    private suspend fun runTts(call: SkillCall, spec: EdgeSkillSpec, args: JSONObject): SkillResult {
        val text = stringArg(args, "text")
        if (text.isEmpty()) return fail(call, spec, t("缺少 text 参数"))
        if (text.length > 2000) return fail(call, spec, t("朗读文本过长（最多 2000 字）"))
        val reader = TtsReader()
        var ok = false
        try {
            ok = reader.speakAll(text)
        } catch (e: Exception) {
            return fail(call, spec, t("端侧朗读执行异常"))
        } finally {
            try {
                reader.shutdown()
            } catch (ignored: Exception) {
            }
        }
        if (!ok) return fail(call, spec, t("端侧朗读未完成（设备不支持或被打断）"))
        return SkillResult(call.id, call.name, true, t("已在设备端完成朗读该文本"), spec.engine)
    }

    private fun runNoteStats(call: SkillCall, spec: EdgeSkillSpec, ctx: SkillContext): SkillResult {
        var session: StudySession? = ctx.sessions.firstOrNull { it.id == ctx.activeId }
        if (session == null && ctx.sessions.isNotEmpty()) session = ctx.sessions[0]
        if (session == null) return fail(call, spec, t("本机暂无学习会话"))
        val counts = HashMap<String, Int>()
        var doubt = 0
        var tags = 0
        for (note in session.notes) {
            val key = note.sourceLabel()
            counts[key] = (counts[key] ?: 0) + 1
            if (note.verify == VerifyState.DOUBT || note.verify == VerifyState.UNCHECKED) doubt++
            tags += note.tagList().size
        }
        val parts = ArrayList<String>()
        for (source in listOf(
            NoteSource.AUDIO, NoteSource.OCR, NoteSource.HANDWRITING,
            NoteSource.PHOTO, NoteSource.RECORDING, NoteSource.DOCUMENT,
            NoteSource.MEDIA, NoteSource.TRANSLATION, NoteSource.MANUAL
        )) {
            val label = sourceLabel(source)
            counts[label]?.let { parts.add(label + " " + it.toString() + t(" 条")) }
        }
        val content = t(
            "会话「{0}」（课程：{1}）：{2} 条笔记；来源分布 {3}",
            session.title, session.course, session.notes.size.toString(),
            if (parts.isNotEmpty()) parts.joinToString(t("、")) else t("无")
        ) + t("；待确认/未核对 ") + doubt.toString() + t(" 条；术语标签 ") + tags.toString() + t(" 个。")
        return SkillResult(call.id, call.name, true, content, spec.engine)
    }

    private fun sourceLabel(source: NoteSource): String = when (source) {
        NoteSource.AUDIO -> t("语音转写")
        NoteSource.OCR -> t("图片识别")
        NoteSource.PHOTO -> t("图片识别")
        NoteSource.RECORDING -> t("现场录音")
        NoteSource.DOCUMENT -> t("文档解析")
        NoteSource.MEDIA -> t("音视频")
        NoteSource.TRANSLATION -> t("翻译")
        NoteSource.MANUAL -> t("手动存疑")
        else -> t("手写笔记")
    }

    private fun fail(call: SkillCall, spec: EdgeSkillSpec, reason: String): SkillResult =
        SkillResult(call.id, call.name, false, reason, spec.engine + t(" · 执行失败"))
}
