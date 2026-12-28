package com.flownote.learning.domain

import com.flownote.learning.model.CloudLLMService
import com.flownote.learning.model.ConfirmedNoteStore
import com.flownote.learning.model.ConfirmedRecord
import com.flownote.learning.model.DocumentParseResult
import com.flownote.learning.model.DocumentParseService
import com.flownote.learning.model.LLMConfig
import com.flownote.learning.model.LLMConfigService
import com.flownote.learning.model.MaterialBackup
import com.flownote.learning.model.MaterialCategory
import com.flownote.learning.model.MaterialItem
import com.flownote.learning.model.MaterialOrganizeService
import com.flownote.learning.model.MaterialStore
import com.flownote.learning.model.NoteItem
import com.flownote.learning.model.OrganizeResult
import com.flownote.learning.model.ProfileSnapshotStore
import com.flownote.learning.model.StudySession

/**
 * 资料库用例：把资料库面板对资料库、确认库、整理、文档解析与画像快照的读写收拢到一处。
 *
 * 阶段 1 只做薄封装：参数、返回值、suspend 属性与调用顺序都与原界面调用点保持一致，
 * 界面层不再直接接触 Store / Service object。
 *
 * 「确认库 + 资料库回滚」不在这里重复实现，统一复用
 * [com.flownote.learning.domain.NoteUseCases.restoreConfirmedAndMaterial]。
 */
class MaterialUseCases(private val editor: SessionEditor) {

    // ---------- 资料库 ----------

    /** 读取全部资料；存储不可用或读取失败时返回 null（不能把「读不到」当成「为空」）。 */
    suspend fun allMaterialsOrNull(): List<MaterialItem>? = MaterialStore.allOrNull()

    /** 读取全部资料；读取失败退化为空列表（仅用于展示兜底）。 */
    suspend fun allMaterials(): List<MaterialItem> = MaterialStore.all()

    /** 新增一条资料。 */
    suspend fun addMaterial(item: MaterialItem): Boolean = MaterialStore.add(item)

    /** 覆盖更新一条资料（按 id 定位）。 */
    suspend fun updateMaterial(item: MaterialItem): Boolean = MaterialStore.update(item)

    /** 删除一条资料（同时清理其分类归属）。 */
    suspend fun removeMaterial(id: String): Boolean = MaterialStore.remove(id)

    /** 整体保存整理出的分类结果。 */
    suspend fun applyMaterialCategories(categories: List<MaterialCategory>): Boolean =
        MaterialStore.applyCategories(categories)

    /** 拍下某条资料与全部分类的快照，供失败回滚使用。 */
    suspend fun snapshotMaterial(id: String): MaterialBackup = MaterialStore.snapshot(id)

    /** 把某条资料与全部分类恢复到快照。 */
    suspend fun restoreMaterialSnapshot(id: String, backup: MaterialBackup): Boolean =
        MaterialStore.restoreSnapshot(id, backup)

    // ---------- 确认库 ----------

    /** 读取全部确认记录；存储不可用或读取失败时返回 null。 */
    suspend fun allConfirmedOrNull(): List<ConfirmedRecord>? = ConfirmedNoteStore.allOrNull()

    /** 读取单条确认记录；不存在或读取失败返回 null。 */
    suspend fun confirmedRecord(noteId: String): ConfirmedRecord? = ConfirmedNoteStore.get(noteId)

    /** 写入（或覆盖）一条确认记录。 */
    suspend fun putConfirmedRecord(
        note: NoteItem,
        sessionId: String,
        course: String,
        scene: String,
        sessionCreatedAt: Long
    ): Boolean = ConfirmedNoteStore.put(note, sessionId, course, scene, sessionCreatedAt)

    /** 按快照写回一条确认记录（保持原有顺序）。 */
    suspend fun restoreConfirmedRecord(record: ConfirmedRecord): Boolean = ConfirmedNoteStore.restore(record)

    /** 移除一条确认记录。 */
    suspend fun removeConfirmedRecord(noteId: String): Boolean = ConfirmedNoteStore.remove(noteId)

    // ---------- 一键整理 ----------

    /** 读取当前大模型配置。 */
    suspend fun loadLlmConfig(): LLMConfig = LLMConfigService.load()

    /** 发起资料整理（云端或端侧兜底由 Service 内部决定）。 */
    suspend fun organizeMaterials(
        materials: List<MaterialItem>,
        sessions: List<StudySession>,
        config: LLMConfig,
        cancelKey: String
    ): OrganizeResult = MaterialOrganizeService.organize(materials, sessions, config, cancelKey)

    /** 按取消键取消进行中的整理请求。 */
    fun cancelOrganize(cancelKey: String) = CloudLLMService.cancel(cancelKey)

    // ---------- 文档解析 ----------

    /** 解析沙箱内的 pdf / docx / pptx，返回正文与提示文案。 */
    suspend fun parseDocument(sandboxPath: String, suffix: String): DocumentParseResult =
        DocumentParseService.parse(sandboxPath, suffix)

    // ---------- 画像快照 ----------

    /** 资料或确认库变更后刷新画像快照（使用当前会话快照）。 */
    suspend fun refreshProfileSnapshot() {
        ProfileSnapshotStore.refresh(editor.currentSessions)
    }

    // ---------- 启动对账 ----------

    /** 读取全部确认记录；读取失败退化为空列表。 */
    suspend fun allConfirmed(): List<ConfirmedRecord> = ConfirmedNoteStore.all()

    /** 按已确认笔记补齐资料库镜像（幂等：已存在且字段齐全则不改动）。 */
    suspend fun ensureMaterialFromNote(
        note: NoteItem,
        course: String,
        scene: String,
        sessionCreatedAt: Long,
        sessionId: String
    ): Boolean = MaterialStore.ensureFromNote(note, course, scene, sessionCreatedAt, sessionId)
}
