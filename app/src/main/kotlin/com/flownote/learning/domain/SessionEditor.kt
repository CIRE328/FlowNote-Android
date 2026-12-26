package com.flownote.learning.domain

import com.flownote.learning.model.StudySession

/**
 * 会话状态读写口：由 ViewModel 实现，用例层通过它读写当前会话快照。
 * 这样用例层不依赖 Compose / AndroidViewModel，可直接用内存实现做单测。
 */
interface SessionEditor {
    /** 当前内存中的会话快照。 */
    val currentSessions: List<StudySession>

    /** 以变换函数提交会话：持久化成功后才替换内存状态，失败返回 false 且无副作用。 */
    suspend fun commitSessions(transform: (List<StudySession>) -> List<StudySession>): Boolean

    /** 用已持久化的快照替换内存状态（用于已在用例内完成持久化的场景）。 */
    fun publishSessions(sessions: List<StudySession>)
}
