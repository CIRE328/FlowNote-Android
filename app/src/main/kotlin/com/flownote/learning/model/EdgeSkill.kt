package com.flownote.learning.model

import com.flownote.learning.R
import kotlinx.serialization.json.JsonObject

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
            title = t(R.string.edgeskill_on_device_ocr),
            description = t(R.string.edgeskill_recognize_text_in_local_images_blackboar),
            engine = t(R.string.edgeskill_ml_kit_on_device_offline_ocr_falls_back),
            params = listOf(SkillParamSpec("uri", "string", t(R.string.edgeskill_local_uri_of_the_image_to_recognize_e_g), true))
        ),
        EdgeSkillSpec(
            name = "edge_nlp_terms",
            title = t(R.string.edgeskill_on_device_tokenization_entity_extraction),
            description = t(R.string.edgeskill_tokenize_a_chinese_text_and_extract_enti),
            engine = t(R.string.edgeskill_rule_based_tokenizer_online_llm_ner_andr),
            params = listOf(SkillParamSpec("text", "string", t(R.string.edgeskill_chinese_text_to_analyze), true))
        ),
        EdgeSkillSpec(
            name = "edge_read_aloud",
            title = t(R.string.edgeskill_on_device_text_to_speech_tts),
            description = t(R.string.edgeskill_read_text_aloud_with_the_device_speech_e),
            engine = t(R.string.edgeskill_android_texttospeech_on_device_offline_t),
            sideEffect = true,
            params = listOf(SkillParamSpec("text", "string", t(R.string.edgeskill_text_to_read_aloud), true))
        ),
        EdgeSkillSpec(
            name = "edge_note_stats",
            title = t(R.string.edgeskill_local_note_statistics),
            description = t(R.string.edgeskill_count_notes_source_distribution_items_to),
            engine = t(R.string.edgeskill_local_rule_based_statistics_no_model),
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
                    description = spec.description + t(R.string.edgeskill_on_device) + spec.engine + t(R.string.edgeskill_ke032f3),
                    parameters = LLMToolParameters("object", properties, required)
                )
            )
        }
    }

    fun describe(): String {
        val sb = StringBuilder()
        sb.append(t(R.string.edgeskill_the_following_helper_skills_can_be_calle)).append("\n")
        for (spec in specs()) {
            sb.append("- ").append(spec.name).append("：").append(spec.description).append("\n")
        }
        sb.append(t(R.string.edgeskill_if_the_current_model_does_not_support_to))
        return sb.toString()
    }

    fun find(name: String): EdgeSkillSpec? = specs().firstOrNull { it.name == name }
}

object SkillExecutor {
    /** 执行前校验技能名、JSON 参数与必填参数；通过时返回 null，否则返回明确失败原因。 */
    fun precheck(call: SkillCall): String? {
        val spec = EdgeSkillRegistry.find(call.name) ?: return t(R.string.edgeskill_unknown_skill) + call.name
        val args = parseJsonObject(call.arguments)
            ?: return t(R.string.edgeskill_arguments_are_not_valid_json)
        for (p in spec.params) {
            if (p.required) {
                val value = args.stringStrictOrNull(p.name)
                if (value == null || value.trim().isEmpty()) {
                    return t(R.string.edgeskill_missing_required_parameter) + p.name
                }
            }
        }
        return null
    }

    suspend fun execute(call: SkillCall, ctx: SkillContext): SkillResult {
        val spec = EdgeSkillRegistry.find(call.name) ?: return SkillResult(
            call.id, call.name, false, t(R.string.edgeskill_unknown_skill) + call.name, t(R.string.edgeskill_not_executed)
        )
        val args = parseJsonObject(call.arguments)
            ?: return fail(call, spec, t(R.string.edgeskill_arguments_are_not_valid_json))
        val invalid = precheck(call)
        if (invalid != null) return fail(call, spec, invalid)
        return when (call.name) {
            "edge_ocr" -> runOcr(call, spec, args, ctx)
            "edge_nlp_terms" -> runNlp(call, spec, args)
            "edge_read_aloud" -> runTts(call, spec, args)
            else -> runNoteStats(call, spec, ctx)
        }
    }

    private fun stringArg(args: JsonObject, name: String): String = args.stringStrictOrNull(name) ?: ""

    private suspend fun runOcr(call: SkillCall, spec: EdgeSkillSpec, args: JsonObject, ctx: SkillContext): SkillResult {
        val uri = stringArg(args, "uri")
        if (uri.isEmpty()) return fail(call, spec, t(R.string.edgeskill_missing_uri_parameter))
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
        if (!allowed) return fail(call, spec, t(R.string.edgeskill_only_images_already_in_local_notes_can_b))
        val result = AICapabilityService.recognizeImage(uri)
        if (!result.success) return fail(call, spec, result.message)
        return SkillResult(
            call.id, call.name, true,
            if (result.text.isNotEmpty()) result.text else t(R.string.edgeskill_no_text_recognized_in_the_image),
            spec.engine
        )
    }

    private suspend fun runNlp(call: SkillCall, spec: EdgeSkillSpec, args: JsonObject): SkillResult {
        val text = stringArg(args, "text")
        if (text.isEmpty()) return fail(call, spec, t(R.string.edgeskill_missing_text_parameter))
        val analysis = NlpService.analyze(text, featureKey = LLM_FEATURE_PROFILE_QA)
        if (!analysis.ok) return fail(call, spec, analysis.reason)
        val content = t(R.string.edgeskill_s_0_tokens_terms_1_entity_tags_2_note_3,
            analysis.wordCount.toString(),
            analysis.terms.joinToString(t(R.string.edgeskill_k641e74)),
            analysis.tags.joinToString(t(R.string.edgeskill_k641e74)),
            analysis.reason
        )
        return SkillResult(call.id, call.name, true, content, spec.engine)
    }

    private suspend fun runTts(call: SkillCall, spec: EdgeSkillSpec, args: JsonObject): SkillResult {
        val text = stringArg(args, "text")
        if (text.isEmpty()) return fail(call, spec, t(R.string.edgeskill_missing_text_parameter))
        if (text.length > 2000) return fail(call, spec, t(R.string.edgeskill_text_too_long_to_read_aloud_max_2000_cha))
        val reader = TtsReader()
        var ok = false
        try {
            ok = reader.speakAll(text)
        } catch (e: Exception) {
            return fail(call, spec, t(R.string.edgeskill_on_device_read_aloud_execution_error))
        } finally {
            try {
                reader.shutdown()
            } catch (ignored: Exception) {
            }
        }
        if (!ok) return fail(call, spec, t(R.string.edgeskill_on_device_read_aloud_did_not_complete_un))
        return SkillResult(call.id, call.name, true, t(R.string.edgeskill_the_text_has_been_read_aloud_on_the_devi), spec.engine)
    }

    private fun runNoteStats(call: SkillCall, spec: EdgeSkillSpec, ctx: SkillContext): SkillResult {
        var session: StudySession? = ctx.sessions.firstOrNull { it.id == ctx.activeId }
        if (session == null && ctx.sessions.isNotEmpty()) session = ctx.sessions[0]
        if (session == null) return fail(call, spec, t(R.string.edgeskill_no_study_session_on_this_device))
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
            counts[label]?.let { parts.add(label + " " + it.toString() + t(R.string.edgeskill_items)) }
        }
        val content = t(R.string.edgeskill_session_0_course_1_2_notes_source_distri,
            session.title, session.course, session.notes.size.toString(),
            if (parts.isNotEmpty()) parts.joinToString(t(R.string.edgeskill_k641e74)) else t(R.string.edgeskill_none)
        ) + t(R.string.edgeskill_to_confirm_unchecked) + doubt.toString() + t(R.string.edgeskill_item_s_term_tags) + tags.toString() + t(R.string.edgeskill_k7f570f)
        return SkillResult(call.id, call.name, true, content, spec.engine)
    }

    private fun sourceLabel(source: NoteSource): String = when (source) {
        NoteSource.AUDIO -> t(R.string.data_voice_transcription)
        NoteSource.OCR -> t(R.string.data_image_ocr)
        NoteSource.PHOTO -> t(R.string.data_image_ocr)
        NoteSource.RECORDING -> t(R.string.data_live_recording)
        NoteSource.DOCUMENT -> t(R.string.data_document_parse)
        NoteSource.MEDIA -> t(R.string.data_audio_video)
        NoteSource.TRANSLATION -> t(R.string.data_translation)
        NoteSource.MANUAL -> t(R.string.data_mark_doubt)
        else -> t(R.string.data_handwritten_note)
    }

    private fun fail(call: SkillCall, spec: EdgeSkillSpec, reason: String): SkillResult =
        SkillResult(call.id, call.name, false, reason, spec.engine + t(R.string.edgeskill_execution_failed))
}
