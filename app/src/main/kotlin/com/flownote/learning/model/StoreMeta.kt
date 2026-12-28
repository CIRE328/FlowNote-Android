package com.flownote.learning.model

import com.flownote.learning.data.MetaEntity
import com.flownote.learning.data.StorageBackend

/**
 * Room 内的元数据读写：数据版本号、接力防重放列表。
 *
 * 这些字段原先存在 DataStore，与 Room 里的业务行分属两个存储，写入无法一起提交/回滚。
 * 迁入库内 meta 表后，调用方可以在同一个事务里「写业务行 + 写元数据」，
 * 进程被杀也不会留下「数据已写、版本号没写」的半个状态。
 */
internal object StoreMeta {
    const val KEY_MATERIAL_VERSION = "flownote_materials_version"
    const val KEY_CONFIRMED_VERSION = "flownote_confirmed_db_version"
    const val KEY_RELAY_IMPORTED = "relay_imported_package_ids"

    /** 与 RelayService 原有的上限保持一致：只保留最近若干条已导入包。 */
    private const val MAX_IMPORTED = 200

    suspend fun read(backend: StorageBackend, key: String): String? = backend.metaDao.get(key)

    suspend fun write(backend: StorageBackend, key: String, value: String) {
        backend.metaDao.put(MetaEntity(key, value))
    }

    suspend fun remove(backend: StorageBackend, key: String) {
        backend.metaDao.remove(key)
    }

    /**
     * 读取版本号。meta 中尚无记录时（从旧版本升级），把 DataStore 里的旧版本号搬进来，
     * 保持画像缓存签名连续，避免升级后所有画像被迫重建或误判为未变化。
     */
    suspend fun version(backend: StorageBackend, key: String): Int {
        val stored = read(backend, key)
        if (stored != null) return stored.trim().toIntOrNull() ?: 0
        val legacy = SettingsStore.getString(key, "0").trim().toIntOrNull() ?: 0
        write(backend, key, legacy.toString())
        return legacy
    }

    /** 必须在调用方的同一个事务里执行：版本号的提交/回滚与业务行绑定。 */
    suspend fun bumpVersionInTransaction(backend: StorageBackend, key: String) {
        write(backend, key, (version(backend, key) + 1).toString())
    }

    /** 已导入的接力包 id（新的在前）。旧版 DataStore 记录在首次读取时搬入 meta。 */
    suspend fun importedIds(backend: StorageBackend): List<String> {
        val stored = read(backend, KEY_RELAY_IMPORTED)
        if (stored != null) return stored.split("\n").filter { it.isNotEmpty() }
        val legacy = SettingsStore.getString(KEY_RELAY_IMPORTED, "")
            .split("\n").filter { it.isNotEmpty() }
        if (legacy.isNotEmpty()) write(backend, KEY_RELAY_IMPORTED, legacy.joinToString("\n"))
        return legacy
    }

    /**
     * 记录已导入包。必须在与落库相同的事务里执行，
     * 否则「数据已存、标记没写」的窗口会让同一个 packageId 再次导入。
     */
    suspend fun markImportedInTransaction(backend: StorageBackend, packageId: String) {
        if (packageId.isEmpty()) return
        val ids = importedIds(backend).toMutableList()
        if (ids.contains(packageId)) return
        ids.add(0, packageId)
        while (ids.size > MAX_IMPORTED) ids.removeAt(ids.size - 1)
        write(backend, KEY_RELAY_IMPORTED, ids.joinToString("\n"))
    }
}