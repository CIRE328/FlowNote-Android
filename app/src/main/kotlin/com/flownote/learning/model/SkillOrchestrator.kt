package com.flownote.learning.model

import com.flownote.learning.R

const val MAX_TOOL_ROUNDS = 3

// 兼容各语言服务端返回的“不支持工具/函数调用”错误文案（仅用于降级判断，不是给模型的提示词）。
private val TOOL_UNSUPPORTED_HINTS = listOf(
    "tool", "function", "function_call", "tool_choice", "tool_calls",
    "工具", "函数", "ツール", "関数", "도구", "함수",
    "werkzeug", "funktion", "outil", "fonction", "herramienta", "función",
    "strumento", "funzione", "ferramenta", "função", "инструмент", "функция",
    "أداة", "دالة", "औजार", "फ़ंक्शन", "การเรียกใช้เครื่องมือ", "פונקציה", "כלי"
)

data class SkillRunOptions(
    val onProgress: ((String) -> Unit)? = null,
    val confirmSideEffect: (suspend (String, String) -> Boolean)? = null,
    val cancelKey: String? = null
)

object SkillOrchestrator {
    fun isToolUnsupportedError(error: String): Boolean {
        val lower = error.lowercase()
        return TOOL_UNSUPPORTED_HINTS.any { lower.contains(it) }
    }

    suspend fun run(
        systemPrompt: String,
        userText: String,
        config: LLMConfig,
        ctx: SkillContext,
        options: SkillRunOptions? = null
    ): SkillRunResult {
        if (!config.enabled) {
            return failed(t(R.string.cloudllm_cloud_llm_is_off_enable_it_in_llm), true)
        }
        if (!LLMConfigService.isFeatureEnabled(config, LLM_FEATURE_PROFILE_QA)) {
            val reason = if (!LLMConfigService.ready(config)) {
                t(R.string.skill_online_llm_is_not_configured_yet)
            } else {
                t(R.string.skill_profile_q_a_and_skill_orchestration)
            }
            return failed(reason, true)
        }
        // 显式声明为 (String) -> Unit：否则可选链推断出 Unit? 返回值，调用处会报「Unused return value of 'invoke'」
        val progress: (String) -> Unit = { stage -> options?.onProgress?.invoke(stage) }
        val tools = EdgeSkillRegistry.tools()
        var systemWithSkills = false
        val messages = ArrayList<LLMMessage>()
        messages.add(LLMMessage("system", systemPrompt))
        messages.add(LLMMessage("user", userText))
        fun withSkills() {
            if (!systemWithSkills) {
                messages[0] = LLMMessage("system", systemPrompt + "\n\n" + EdgeSkillRegistry.describe())
                systemWithSkills = true
            }
        }
        val calledSkills = ArrayList<String>()
        val skillNotes = ArrayList<String>()
        var degraded = false
        val cancelKey = options?.cancelKey ?: ""

        for (round in 0..MAX_TOOL_ROUNDS) {
            if (cancelKey.isNotEmpty() && CloudLLMService.isCancelled(cancelKey)) {
                return failed(t(R.string.cloudllm_request_cancelled), degraded)
            }
            val isLast = round == MAX_TOOL_ROUNDS
            if (isLast) withSkills()
            progress(t(R.string.skill_requesting_cloud_decision_round_0, (round + 1).toString()))
            var result = CloudLLMService.chat(messages, config, false, if (isLast) emptyList() else tools, cancelKey)
            if (!result.ok && result.statusCode == 400 && round == 0 && isToolUnsupportedError(result.error)) {
                degraded = true
                withSkills()
                progress(t(R.string.skill_the_model_does_not_support_tool_calling))
                result = CloudLLMService.chat(messages, config, false, emptyList(), cancelKey)
            }
            if (!result.ok) return failed(result.error, degraded)
            if (result.toolCalls.isEmpty() || isLast) {
                var answer = result.content
                if (answer.isEmpty() && calledSkills.isNotEmpty()) {
                    answer = t(R.string.skill_the_cloud_returned_no_text_summary,
                        calledSkills.joinToString(t(R.string.edgeskill_k641e74))
                    )
                }
                return SkillRunResult(true, answer, calledSkills, skillNotes, degraded, "")
            }
            messages.add(LLMMessage("assistant", result.content, toolCalls = result.toolCalls))
            for (toolCall in result.toolCalls) {
                val call = toCall(toolCall)
                val spec = EdgeSkillRegistry.find(call.name)
                val title = spec?.title ?: call.name
                val precheckError = SkillExecutor.precheck(call)
                if (precheckError != null) {
                    // 参数校验先于副作用确认，避免用无效参数诱导用户授权
                    val specNote = if (spec != null) spec.engine + t(R.string.edgeskill_execution_failed) else t(R.string.edgeskill_not_executed)
                    calledSkills.add(call.name)
                    skillNotes.add(specNote)
                    messages.add(LLMMessage("tool", precheckError, toolCallId = call.id, name = call.name))
                    continue
                }
                if (spec != null && spec.sideEffect) {
                    var allowed = false
                    val confirm = options?.confirmSideEffect
                    if (confirm != null) allowed = confirm(call.name, title)
                    if (!allowed) {
                        skillNotes.add(t(R.string.skill_user_did_not_allow_executing_0, title))
                        messages.add(
                            LLMMessage(
                                "tool",
                                t(R.string.skill_the_user_declined_or_did_not_confirm, call.name),
                                toolCallId = call.id,
                                name = call.name
                            )
                        )
                        continue
                    }
                }
                progress(t(R.string.skill_calling_0, title))
                var execContent: String
                var execNote: String
                try {
                    val exec = SkillExecutor.execute(call, ctx)
                    execContent = exec.content
                    execNote = exec.note
                } catch (e: Exception) {
                    execContent = t(R.string.skill_on_device_skill_execution_error_0, call.name)
                    execNote = t(R.string.skill_execution_error)
                }
                calledSkills.add(call.name)
                skillNotes.add(execNote)
                messages.add(LLMMessage("tool", execContent, toolCallId = call.id, name = call.name))
            }
        }
        return failed(t(R.string.skill_tool_calling_round_limit_exceeded), degraded)
    }

    private fun toCall(toolCall: LLMToolCall): SkillCall = SkillCall(
        id = toolCall.id,
        name = toolCall.function.name,
        arguments = toolCall.function.arguments.ifEmpty { "{}" }
    )

    private fun failed(error: String, degraded: Boolean): SkillRunResult =
        SkillRunResult(false, "", emptyList(), emptyList(), degraded, error)
}
