package com.flownote.learning.model

const val MAX_TOOL_ROUNDS = 3

private val TOOL_UNSUPPORTED_HINTS = listOf(
    "tool", "function", "function_call", "tool_choice", "tool_calls", "工具", "函数"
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
            return failed(t("云端大模型已关闭，可在「大模型」设置中开启"), true)
        }
        if (!LLMConfigService.isFeatureEnabled(config, LLM_FEATURE_PROFILE_QA)) {
            val reason = if (!LLMConfigService.ready(config)) {
                t("在线大模型尚未配置好，请在「在线大模型」设置中补全")
            } else {
                t("画像问答与技能编排已在「详细功能设置」中关闭")
            }
            return failed(reason, true)
        }
        val progress = { stage: String -> options?.onProgress?.invoke(stage) }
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
                return failed(t("请求已取消"), degraded)
            }
            val isLast = round == MAX_TOOL_ROUNDS
            if (isLast) withSkills()
            progress(t("正在请求云端决策（第 {0} 轮）…", (round + 1).toString()))
            var result = CloudLLMService.chat(messages, config, false, if (isLast) emptyList() else tools, cancelKey)
            if (!result.ok && result.statusCode == 400 && round == 0 && isToolUnsupportedError(result.error)) {
                degraded = true
                withSkills()
                progress(t("模型不支持工具调用，正在降级为纯文本回答…"))
                result = CloudLLMService.chat(messages, config, false, emptyList(), cancelKey)
            }
            if (!result.ok) return failed(result.error, degraded)
            if (result.toolCalls.isEmpty() || isLast) {
                var answer = result.content
                if (answer.isEmpty() && calledSkills.isNotEmpty()) {
                    answer = t(
                        "云端在工具调用轮次内未返回文字总结。本次已在设备端执行技能：{0}。可关闭「端侧技能辅助」后重试。",
                        calledSkills.joinToString(t("、"))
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
                    val specNote = if (spec != null) spec.engine + t(" · 执行失败") else t("未执行")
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
                        skillNotes.add(t("用户未允许执行「{0}」", title))
                        messages.add(
                            LLMMessage(
                                "tool",
                                t("用户已拒绝或未确认执行该有副作用的端侧技能：{0}，请勿假设已执行。", call.name),
                                toolCallId = call.id,
                                name = call.name
                            )
                        )
                        continue
                    }
                }
                progress(t("正在调用{0}…", title))
                var execContent: String
                var execNote: String
                try {
                    val exec = SkillExecutor.execute(call, ctx)
                    execContent = exec.content
                    execNote = exec.note
                } catch (e: Exception) {
                    execContent = t("端侧技能执行异常：{0}", call.name)
                    execNote = t("执行异常")
                }
                calledSkills.add(call.name)
                skillNotes.add(execNote)
                messages.add(LLMMessage("tool", execContent, toolCallId = call.id, name = call.name))
            }
        }
        return failed(t("工具调用轮次超限，已停止"), degraded)
    }

    private fun toCall(toolCall: LLMToolCall): SkillCall = SkillCall(
        id = toolCall.id,
        name = toolCall.function.name,
        arguments = toolCall.function.arguments.ifEmpty { "{}" }
    )

    private fun failed(error: String, degraded: Boolean): SkillRunResult =
        SkillRunResult(false, "", emptyList(), emptyList(), degraded, error)
}
