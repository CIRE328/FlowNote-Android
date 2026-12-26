package com.flownote.learning.di

import com.flownote.learning.domain.NoteUseCases
import com.flownote.learning.domain.SessionEditor
import com.flownote.learning.domain.SessionUseCases

/**
 * 应用级依赖容器（手动 DI）。
 *
 * 数据层（Room 数据库 + 各 Store object、DataStore 设置）是进程内单例，由
 * [com.flownote.learning.data.Storage.init] 与 SettingsStore 在 Application 启动时初始化；
 * 用例层需要绑定到具体的会话状态持有者（ViewModel），因此由容器统一提供工厂方法，
 * 避免 ViewModel / Composable 直接 new 用例并散落依赖。
 */
object AppContainer {

    /** 绑定到指定会话状态读写口的笔记用例。 */
    fun noteUseCases(editor: SessionEditor): NoteUseCases = NoteUseCases(editor)

    /** 绑定到指定会话状态读写口的会话用例。 */
    fun sessionUseCases(editor: SessionEditor): SessionUseCases = SessionUseCases(editor)
}
