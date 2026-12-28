package com.flownote.learning.domain

import com.flownote.learning.model.SessionStore
import com.flownote.learning.model.StudySession
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 会话仓库：进程内唯一持有会话列表与当前会话 id 的内存态，并负责把变更持久化到 [SessionStore]。
 *
 * 用例层通过 [SessionEditor] 读写它；ViewModel 只做委托，不再各自维护会话状态，
 * 因此多个屏级 ViewModel 注入的是同一份会话快照。
 */
class SessionRepository : SessionEditor {

    private val _sessions = MutableStateFlow<List<StudySession>>(emptyList())
    val sessions: StateFlow<List<StudySession>> = _sessions.asStateFlow()

    private val _activeId = MutableStateFlow("")
    val activeId: StateFlow<String> = _activeId.asStateFlow()

    override val currentSessions: List<StudySession> get() = _sessions.value

    /**
     * 会话唯一写入入口：按变换计算新快照并持久化，成功后替换内存状态。
     * 持久化失败时返回 false 且不改变任何状态，由调用方回滚其它存储。
     */
    override suspend fun commitSessions(transform: (List<StudySession>) -> List<StudySession>): Boolean {
        val next = transform(_sessions.value)
        if (next === _sessions.value) return true
        if (!SessionStore.save(next)) return false
        _sessions.value = next
        return true
    }

    override fun publishSessions(sessions: List<StudySession>) {
        _sessions.value = sessions
    }

    /** 仅替换内存快照：调用方已自行完成持久化（如接力合并的带 packageId 事务写入）。 */
    fun updateSessions(list: List<StudySession>) {
        _sessions.value = list
    }

    fun updateActiveId(id: String) {
        _activeId.value = id
    }

    /** 清空内存态（清库 / 恢复出厂后的运行时重置）。 */
    fun reset() {
        _sessions.value = emptyList()
        _activeId.value = ""
    }

    /** 从持久化层读取会话快照（冷启动用；读取失败退化为空列表）。 */
    suspend fun loadFromStore(): List<StudySession> = SessionStore.load()
}
